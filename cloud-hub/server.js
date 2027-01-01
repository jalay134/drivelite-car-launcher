'use strict';

const crypto = require('crypto');
const fs = require('fs');
const path = require('path');
const express = require('express');
const admin = require('firebase-admin');
const { getFirestore, FieldValue } = require('firebase-admin/firestore');

const PROJECT_ID = process.env.GOOGLE_CLOUD_PROJECT || process.env.FIREBASE_PROJECT_ID || 'stellar-post-s6shk';
const DATABASE_ID = process.env.FIRESTORE_DATABASE_ID || 'drivelite-db';
const PORT = Number(process.env.PORT || 8080);

// Load safe public Firebase Web App config (no secrets)
let webConfig = null;
const cfgCandidates = [
  path.join(__dirname, 'firebase-applet-config.json'),
  path.join(__dirname, '..', 'firebase-applet-config.json'),
];
for (const p of cfgCandidates) {
  try {
    if (fs.existsSync(p)) {
      webConfig = JSON.parse(fs.readFileSync(p, 'utf8'));
      break;
    }
  } catch (_) {}
}

if (!admin.apps.length) {
  admin.initializeApp({ projectId: PROJECT_ID });
}
const db = getFirestore(admin.app(), DATABASE_ID);

const app = express();
app.disable('x-powered-by');
app.use(express.json({ limit: '512kb' }));

// Simple CORS support for the DriveLite stereo client and mobile app
app.use((req, res, next) => {
  res.setHeader('Access-Control-Allow-Origin', '*');
  res.setHeader('Access-Control-Allow-Headers', 'Content-Type, Authorization');
  res.setHeader('Access-Control-Allow-Methods', 'GET, POST, DELETE, OPTIONS');
  if (req.method === 'OPTIONS') return res.status(204).end();
  next();
});

// In-memory geocode cache (coarse 4-decimal grid ~11m)
const geocodeCache = new Map();
let lastGeocodeAt = 0;

function sha256(str) {
  return crypto.createHash('sha256').update(String(str)).digest('hex');
}

function clampNum(v, min, max, fallback = 0) {
  const n = Number(v);
  if (!Number.isFinite(n)) return fallback;
  return Math.max(min, Math.min(max, n));
}

function cleanStr(v, maxLen, fallback = '') {
  if (typeof v !== 'string') return fallback;
  const s = v.trim();
  return s.length > maxLen ? s.slice(0, maxLen) : s;
}

function validCoord(lat, lon) {
  return Number.isFinite(lat) && Number.isFinite(lon)
    && lat >= -90 && lat <= 90 && lon >= -180 && lon <= 180
    && (Math.abs(lat) > 0.0001 || Math.abs(lon) > 0.0001);
}

function haversineMeters(lat1, lon1, lat2, lon2) {
  const R = 6371000;
  const toRad = (d) => (d * Math.PI) / 180;
  const dLat = toRad(lat2 - lat1);
  const dLon = toRad(lon2 - lon1);
  const a = Math.sin(dLat / 2) ** 2
    + Math.cos(toRad(lat1)) * Math.cos(toRad(lat2)) * Math.sin(dLon / 2) ** 2;
  return 2 * R * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
}

function defaultTripTitle(startMs) {
  const h = new Date(startMs || Date.now()).getHours();
  if (h >= 5 && h < 12) return 'Morning Drive';
  if (h >= 12 && h < 17) return 'Afternoon Drive';
  if (h >= 17 && h < 21) return 'Evening Drive';
  return 'Night Drive';
}

function formatDateYmd(ms) {
  const d = new Date(ms || Date.now());
  const y = d.getFullYear();
  const m = String(d.getMonth() + 1).padStart(2, '0');
  const day = String(d.getDate()).padStart(2, '0');
  return `${y}-${m}-${day}`;
}

async function reverseGeocode(lat, lon, savedPlaces) {
  if (!validCoord(lat, lon)) return '';

  // 1. Prefer user's saved offline nicknames (Home, Office, etc.) within 250m
  if (Array.isArray(savedPlaces) && savedPlaces.length > 0) {
    let best = null;
    let bestDist = 250;
    for (const p of savedPlaces) {
      const d = haversineMeters(lat, lon, p.lat, p.lon);
      if (d <= bestDist) {
        bestDist = d;
        best = p;
      }
    }
    if (best && best.label) {
      return cleanStr(best.label, 180);
    }
  }

  // 2. Check coarse in-memory cache (~11m)
  const key = `${lat.toFixed(4)},${lon.toFixed(4)}`;
  if (geocodeCache.has(key)) return geocodeCache.get(key);

  // 3. Polite Nominatim reverse geocoding (1 req/sec pacing)
  try {
    const waitMs = Math.max(0, 1050 - (Date.now() - lastGeocodeAt));
    if (waitMs > 0) await new Promise((r) => setTimeout(r, waitMs));
    lastGeocodeAt = Date.now();

    const url = `https://nominatim.openstreetmap.org/reverse?format=jsonv2&lat=${encodeURIComponent(lat)}&lon=${encodeURIComponent(lon)}&zoom=16&addressdetails=1`;
    const ctrl = new AbortController();
    const timer = setTimeout(() => ctrl.abort(), 5000);
    const resp = await fetch(url, {
      headers: {
        'User-Agent': 'DriveLiteCarLauncher/1.4 (https://github.com/jalay134/drivelite-car-launcher)',
        'Accept-Language': 'en',
      },
      signal: ctrl.signal,
    });
    clearTimeout(timer);
    if (!resp.ok) return '';
    const data = await resp.json();
    const a = data.address || {};
    const parts = [
      a.neighbourhood || a.suburb || a.residential || a.hamlet || a.road || a.amenity,
      a.city_district || a.suburb_district || a.town || a.village,
      a.city || a.county || a.state_district,
    ].filter(Boolean);
    const dedup = [...new Set(parts.map((s) => s.trim()))];
    const name = cleanStr(dedup.join(', ') || (data.display_name || '').split(',').slice(0, 3).join(','), 180);
    if (name) {
      if (geocodeCache.size > 2000) geocodeCache.clear();
      geocodeCache.set(key, name);
    }
    return name;
  } catch (_) {
    return '';
  }
}

async function verifyUser(req, res, next) {
  try {
    const auth = req.headers.authorization || '';
    if (!auth.startsWith('Bearer ')) {
      return res.status(401).json({ error: 'Missing Firebase ID token' });
    }
    const idToken = auth.slice(7).trim();
    const decoded = await admin.auth().verifyIdToken(idToken);
    req.user = decoded;
    next();
  } catch (err) {
    return res.status(401).json({ error: 'Invalid or expired sign-in token' });
  }
}

async function verifyDevice(req, res, next) {
  try {
    const auth = req.headers.authorization || '';
    if (!auth.startsWith('Bearer ')) {
      return res.status(401).json({ error: 'Missing device token' });
    }
    const raw = auth.slice(7).trim();
    if (raw.length < 24 || raw.length > 160) {
      return res.status(401).json({ error: 'Malformed device token' });
    }
    const tokenHash = sha256(raw);
    const doc = await db.collection('device_tokens').doc(tokenHash).get();
    if (!doc.exists) {
      return res.status(401).json({ error: 'Stereo is not paired or was unlinked' });
    }
    const data = doc.data();
    if (!data || data.revoked === true || !data.uid || !data.deviceId) {
      return res.status(401).json({ error: 'Stereo pairing was revoked' });
    }
    const devDoc = await db.collection('users').doc(data.uid).collection('devices').doc(data.deviceId).get();
    if (!devDoc.exists || (devDoc.data() && devDoc.data().revoked === true)) {
      return res.status(401).json({ error: 'Stereo was unlinked from your account' });
    }
    req.device = { ...data, tokenHash };
    next();
  } catch (err) {
    return res.status(500).json({ error: 'Device auth error' });
  }
}

function maskEmail(email) {
  if (!email || !email.includes('@')) return 'Google Account';
  const [user, dom] = email.split('@');
  const shown = user.length <= 2 ? user[0] : user.slice(0, 2);
  return `${shown}***@${dom}`;
}

function normalizeRouteJson(rawRoute) {
  try {
    let arr = rawRoute;
    if (typeof rawRoute === 'string') arr = JSON.parse(rawRoute);
    if (!Array.isArray(arr)) return '[]';
    const out = [];
    for (let i = 0; i < arr.length && out.length < 250; i++) {
      const pt = arr[i];
      let lat, lon;
      if (Array.isArray(pt) && pt.length >= 2) {
        lat = Number(pt[0]);
        lon = Number(pt[1]);
      } else if (pt && typeof pt === 'object') {
        lat = Number(pt.lat);
        lon = Number(pt.lon !== undefined ? pt.lon : pt.lng);
      }
      if (validCoord(lat, lon)) {
        out.push([Number(lat.toFixed(5)), Number(lon.toFixed(5))]);
      }
    }
    const encoded = JSON.stringify(out);
    return encoded.length <= 20000 ? encoded : '[]';
  } catch (_) {
    return '[]';
  }
}

// --- Public Config & Health ---

app.get('/api/health', (_req, res) => {
  res.json({ ok: true, service: 'drivelite-cloud-hub', database: DATABASE_ID });
});

app.get('/firebase-config.json', (_req, res) => {
  if (!webConfig) {
    return res.status(500).json({ error: 'Firebase web config missing' });
  }
  res.setHeader('Cache-Control', 'no-store');
  res.json({
    apiKey: webConfig.apiKey,
    appId: webConfig.appId,
    authDomain: webConfig.authDomain,
    messagingSenderId: webConfig.messagingSenderId,
    projectId: webConfig.projectId,
    storageBucket: webConfig.storageBucket,
    firestoreDatabaseId: webConfig.firestoreDatabaseId || DATABASE_ID,
  });
});

// --- Owner Endpoints (Verified Firebase Auth Google Sign-In) ---

app.post('/api/pair/create', verifyUser, async (req, res) => {
  try {
    const uid = req.user.uid;
    const email = req.user.email || '';
    const expiresAtMs = Date.now() + 10 * 60 * 1000;

    // Generate cryptographically random 6-digit code
    let code = '';
    for (let attempt = 0; attempt < 5; attempt++) {
      const candidate = String(crypto.randomInt(100000, 1000000));
      const ref = db.collection('pair_codes').doc(candidate);
      const snap = await ref.get();
      if (!snap.exists || snap.data().used || snap.data().expiresAtMs < Date.now()) {
        await ref.set({
          uid,
          accountLabel: maskEmail(email),
          displayName: cleanStr(req.user.name || '', 60, 'DriveLite User'),
          expiresAtMs,
          used: false,
          createdAt: FieldValue.serverTimestamp(),
        });
        code = candidate;
        break;
      }
    }
    if (!code) {
      return res.status(503).json({ error: 'Could not allocate pairing code. Try again.' });
    }
    res.json({ code, expiresAtMs });
  } catch (err) {
    console.error('pair/create error:', err);
    res.status(500).json({ error: 'Failed to create pairing code' });
  }
});

app.post('/api/devices/revoke', verifyUser, async (req, res) => {
  try {
    const uid = req.user.uid;
    const deviceId = cleanStr(req.body && req.body.deviceId, 80);
    if (!deviceId) return res.status(400).json({ error: 'Missing deviceId' });

    const devRef = db.collection('users').doc(uid).collection('devices').doc(deviceId);
    const devSnap = await devRef.get();
    if (!devSnap.exists) return res.status(404).json({ error: 'Device not found' });

    // Revoke every matching token in server-only device_tokens
    const tokensSnap = await db.collection('device_tokens')
      .where('uid', '==', uid)
      .where('deviceId', '==', deviceId)
      .get();
    const batch = db.batch();
    tokensSnap.forEach((doc) => batch.delete(doc.ref));
    batch.delete(devRef);
    await batch.commit();

    res.json({ ok: true, deviceId });
  } catch (err) {
    console.error('devices/revoke error:', err);
    res.status(500).json({ error: 'Failed to revoke stereo' });
  }
});

app.get('/api/odometer', verifyUser, async (req, res) => {
  try {
    const uid = req.user.uid;
    const odoRef = db.collection('users').doc(uid).collection('meta').doc('odometer');
    const odoSnap = await odoRef.get();
    let odo = odoSnap.exists ? odoSnap.data() : { baseKm: 0, setAtMs: 0, currentKm: 0, updatedAtMs: 0, source: '' };
    const setAt = Number(odo.setAtMs) || 0;
    if (setAt > 0) {
      const computedKm = await computeOdometerKm(uid, odo);
      odo = { ...odo, currentKm: computedKm };
    } else {
      const tripsSnap = await db.collection('users').doc(uid).collection('trips').get();
      let totalMeters = 0;
      tripsSnap.forEach((doc) => {
        const t = doc.data();
        if (t && Number(t.meters) > 0) totalMeters += Number(t.meters);
      });
      odo = { ...odo, currentKm: Number((totalMeters / 1000).toFixed(2)) };
    }
    res.json({ ok: true, odometer: odo });
  } catch (err) {
    console.error('get odometer error:', err);
    res.status(500).json({ error: 'Failed to load odometer' });
  }
});

app.post('/api/odometer', verifyUser, async (req, res) => {
  try {
    const uid = req.user.uid;
    const baseKm = clampNum(req.body && req.body.baseKm, 0, 9999999, -1);
    if (baseKm < 0) return res.status(400).json({ error: 'Invalid odometer reading' });
    const nowMs = Date.now();
    const odo = {
      baseKm: Number(baseKm.toFixed(2)),
      setAtMs: nowMs,
      currentKm: Number(baseKm.toFixed(2)),
      updatedAtMs: nowMs,
      source: 'web',
    };
    await db.collection('users').doc(uid).collection('meta').doc('odometer').set(odo, { merge: false });
    res.json({ ok: true, odometer: odo });
  } catch (err) {
    console.error('set odometer error:', err);
    res.status(500).json({ error: 'Failed to update odometer' });
  }
});

// --- Car Stereo Endpoints (One-time pairing + Scoped Device Token) ---

app.post('/api/pair/exchange', async (req, res) => {
  try {
    const rawCode = cleanStr(req.body && req.body.code, 12).replace(/\D+/g, '');
    const deviceName = cleanStr(req.body && req.body.deviceName, 80, 'Car Stereo');
    if (rawCode.length !== 6) {
      return res.status(400).json({ error: 'Enter the 6-digit code shown in the DriveLite mobile app.' });
    }

    const codeRef = db.collection('pair_codes').doc(rawCode);
    const result = await db.runTransaction(async (tx) => {
      const snap = await tx.get(codeRef);
      if (!snap.exists) {
        return { status: 404, error: 'Invalid pairing code.' };
      }
      const data = snap.data();
      if (data.used) {
        return { status: 409, error: 'This code was already used. Generate a new one in the phone app.' };
      }
      if (Date.now() > Number(data.expiresAtMs || 0)) {
        return { status: 410, error: 'This code expired. Generate a new 6-digit code in the phone app.' };
      }

      const deviceId = 'stereo_' + crypto.randomBytes(6).toString('hex');
      const rawToken = crypto.randomBytes(32).toString('base64url');
      const tokenHash = sha256(rawToken);

      tx.update(codeRef, { used: true, usedAt: FieldValue.serverTimestamp(), deviceId });
      tx.set(db.collection('users').doc(data.uid).collection('devices').doc(deviceId), {
        deviceId,
        ownerId: data.uid,
        deviceName,
        lastSyncMs: 0,
        revoked: false,
        createdAt: FieldValue.serverTimestamp(),
      });
      tx.set(db.collection('device_tokens').doc(tokenHash), {
        uid: data.uid,
        deviceId,
        deviceName,
        revoked: false,
        lastSyncMs: 0,
        createdAt: FieldValue.serverTimestamp(),
      });

      return {
        status: 200,
        deviceId,
        deviceToken: rawToken,
        accountLabel: data.accountLabel || 'Google Account',
      };
    });

    if (result.status !== 200) {
      return res.status(result.status).json({ error: result.error });
    }
    res.json({
      deviceId: result.deviceId,
      deviceToken: result.deviceToken,
      accountLabel: result.accountLabel,
    });
  } catch (err) {
    console.error('pair/exchange error:', err);
    res.status(500).json({ error: 'Pairing failed. Try again on Wi-Fi.' });
  }
});

app.post('/api/trips/sync', verifyDevice, async (req, res) => {
  try {
    const uid = req.device.uid;
    const deviceId = req.device.deviceId;
    const deviceName = req.device.deviceName || 'Car Stereo';
    const trips = req.body && Array.isArray(req.body.trips) ? req.body.trips.slice(0, 20) : [];
    const incomingOdo = req.body && req.body.odometer && typeof req.body.odometer === 'object' ? req.body.odometer : null;

    if (trips.length === 0 && !incomingOdo) {
      return res.json({ synced: [], serverTimeMs: Date.now() });
    }

    // Load saved user place nicknames (Home, Office, etc.) once per sync batch
    const placesSnap = trips.length > 0 ? await db.collection('users').doc(uid).collection('places').get() : null;
    const savedPlaces = [];
    if (placesSnap) {
      placesSnap.forEach((doc) => {
        const p = doc.data();
        if (p && p.label && validCoord(p.lat, p.lon)) {
          savedPlaces.push({ label: p.label, lat: p.lat, lon: p.lon });
        }
      });
    }

    const synced = [];
    for (const raw of trips) {
      if (!raw || typeof raw !== 'object') continue;
      const clientTripId = cleanStr(raw.tripId || raw.clientTripId, 80).replace(/[^a-zA-Z0-9_-]/g, '');
      if (!clientTripId) continue;

      const startMs = Math.max(0, Math.round(Number(raw.startMs) || Date.now()));
      const endMs = Math.max(startMs, Math.round(Number(raw.endMs) || startMs));
      const meters = clampNum(raw.meters, 0, 5000000, 0);
      if (meters < 10) continue;

      const durationHours = Math.max(10_000, endMs - startMs) / 3_600_000;
      const computedAvg = (meters / 1000) / durationHours;
      const avgKmh = Number(clampNum(raw.avgKmh > 0 ? raw.avgKmh : computedAvg, 0, 300, 0).toFixed(1));
      const maxKmh = Number(clampNum(raw.maxKmh, 0, 350, 0).toFixed(1));

      const startLat = clampNum(raw.startLat, -90, 90, 0);
      const startLon = clampNum(raw.startLon, -180, 180, 0);
      const endLat = clampNum(raw.endLat, -90, 90, 0);
      const endLon = clampNum(raw.endLon, -180, 180, 0);

      let startName = cleanStr(raw.startName, 180);
      let endName = cleanStr(raw.endName, 180);

      if (!startName && validCoord(startLat, startLon)) {
        startName = await reverseGeocode(startLat, startLon, savedPlaces);
      }
      if (!endName && validCoord(endLat, endLon)) {
        if (haversineMeters(startLat, startLon, endLat, endLon) < 80 && startName) {
          endName = startName;
        } else {
          endName = await reverseGeocode(endLat, endLon, savedPlaces);
        }
      }

      const tripRef = db.collection('users').doc(uid).collection('trips').doc(clientTripId);
      const existing = await tripRef.get();
      const rawDate = cleanStr(raw.date, 12);
      const dateStr = /^[0-9]{4}-[0-9]{2}-[0-9]{2}$/.test(rawDate) ? rawDate : formatDateYmd(startMs);
      const title = existing.exists && existing.data().title
        ? cleanStr(existing.data().title, 80)
        : cleanStr(raw.title, 80, defaultTripTitle(startMs));

      const payload = {
        tripId: clientTripId,
        ownerId: uid,
        tripNumber: Math.max(1, Math.min(100000, Math.round(Number(raw.tripNumber) || 1))),
        date: dateStr,
        title,
        meters: Number(meters.toFixed(1)),
        startMs,
        endMs,
        avgKmh,
        maxKmh,
        startLat: Number(startLat.toFixed(6)),
        startLon: Number(startLon.toFixed(6)),
        endLat: Number(endLat.toFixed(6)),
        endLon: Number(endLon.toFixed(6)),
        startName: existing.exists && existing.data().startName ? existing.data().startName : startName,
        endName: existing.exists && existing.data().endName ? existing.data().endName : endName,
        routeJson: normalizeRouteJson(raw.routeJson || raw.route),
        deviceId,
        deviceName,
        syncedAt: FieldValue.serverTimestamp(),
      };

      await tripRef.set(payload, { merge: false });
      synced.push({
        tripId: clientTripId,
        startName: payload.startName,
        endName: payload.endName,
        title: payload.title,
      });
    }

    const nowMs = Date.now();
    // Reconcile odometer reading (newer manual set wins; otherwise advance by trip km)
    const odoRef = db.collection('users').doc(uid).collection('meta').doc('odometer');
    const odoSnap = await odoRef.get();
    let odo = odoSnap.exists ? odoSnap.data() : { baseKm: 0, setAtMs: 0, currentKm: 0, updatedAtMs: 0, source: '' };

    if (incomingOdo) {
      const inBase = clampNum(incomingOdo.baseKm, 0, 9999999, -1);
      const inSetAt = Math.max(0, Math.round(Number(incomingOdo.setAtMs) || 0));
      const inCurr = clampNum(incomingOdo.currentKm, 0, 9999999, -1);
      if (inSetAt > Number(odo.setAtMs || 0) && inBase >= 0) {
        odo = {
          baseKm: Number(inBase.toFixed(2)),
          setAtMs: inSetAt,
          currentKm: Number(Math.max(inBase, inCurr >= 0 ? inCurr : inBase).toFixed(2)),
          updatedAtMs: nowMs,
          source: 'stereo',
        };
      } else if (inCurr > Number(odo.currentKm || 0) && inSetAt === Number(odo.setAtMs || 0)) {
        odo.currentKm = Number(inCurr.toFixed(2));
        odo.updatedAtMs = nowMs;
      }
      await odoRef.set(odo, { merge: true });
    } else if (trips.length > 0 && Number(odo.setAtMs || 0) > 0) {
      const computedKm = await computeOdometerKm(uid, odo);
      if (computedKm > Number(odo.currentKm || 0)) {
        odo.currentKm = computedKm;
        odo.updatedAtMs = nowMs;
        await odoRef.set(odo, { merge: true });
      }
    }

    await db.collection('users').doc(uid).collection('devices').doc(deviceId)
      .set({ lastSyncMs: nowMs }, { merge: true });
    await db.collection('device_tokens').doc(req.device.tokenHash)
      .set({ lastSyncMs: nowMs }, { merge: true });

    res.json({ synced, odometer: odo, serverTimeMs: nowMs });
  } catch (err) {
    console.error('trips/sync error:', err);
    res.status(500).json({ error: 'Trip sync failed' });
  }
});

async function computeOdometerKm(uid, odo) {
  const baseKm = Number(odo && odo.baseKm) || 0;
  const setAtMs = Number(odo && odo.setAtMs) || 0;
  const storedCurr = Number(odo && odo.currentKm) || baseKm;
  if (setAtMs <= 0) return Number(storedCurr.toFixed(2));
  const tripsSnap = await db.collection('users').doc(uid).collection('trips')
    .where('endMs', '>', setAtMs)
    .get();
  let extraMeters = 0;
  tripsSnap.forEach((doc) => {
    const t = doc.data();
    if (t && Number(t.meters) > 0 && Number(t.startMs) >= setAtMs - 60_000) {
      extraMeters += Number(t.meters);
    }
  });
  return Number(Math.max(storedCurr, baseKm + extraMeters / 1000).toFixed(2));
}

app.post('/api/odometer/set', verifyDevice, async (req, res) => {
  try {
    const uid = req.device.uid;
    const baseKm = clampNum(req.body && req.body.baseKm, 0, 9999999, -1);
    const setAtMs = Math.max(0, Math.round(Number(req.body && req.body.setAtMs) || Date.now()));
    if (baseKm < 0) return res.status(400).json({ error: 'Invalid odometer reading' });
    const odo = {
      baseKm: Number(baseKm.toFixed(2)),
      setAtMs,
      currentKm: Number(baseKm.toFixed(2)),
      updatedAtMs: Date.now(),
      source: 'stereo',
    };
    await db.collection('users').doc(uid).collection('meta').doc('odometer').set(odo, { merge: false });
    res.json({ ok: true, odometer: odo });
  } catch (err) {
    console.error('odometer/set error:', err);
    res.status(500).json({ error: 'Failed to save odometer reading' });
  }
});

// --- Native Android Companion App API (OAuth handoff + Scoped Mobile Token) ---

async function verifyMobile(req, res, next) {
  try {
    const auth = req.headers.authorization || '';
    if (!auth.startsWith('Bearer ')) {
      return res.status(401).json({ error: 'Please sign in again.' });
    }
    const raw = auth.slice(7).trim();
    if (raw.length < 24 || raw.length > 160) {
      return res.status(401).json({ error: 'Invalid mobile session token.' });
    }
    const tokenHash = sha256(raw);
    const doc = await db.collection('device_tokens').doc(tokenHash).get();
    if (!doc.exists) {
      return res.status(401).json({ error: 'Session expired or signed out.' });
    }
    const data = doc.data();
    if (!data || data.revoked === true || !data.uid || data.role !== 'mobile') {
      return res.status(401).json({ error: 'Session is no longer valid.' });
    }
    req.mobile = { ...data, tokenHash };
    next();
  } catch (err) {
    return res.status(500).json({ error: 'Auth verification failed' });
  }
}

app.post('/api/mobile/handoff', verifyUser, async (req, res) => {
  try {
    const uid = req.user.uid;
    const email = cleanStr(req.user.email || '', 320);
    const displayName = cleanStr(req.user.name || '', 100, 'DriveLite User');
    const photoURL = cleanStr(req.user.picture || '', 2048);
    const expiresAtMs = Date.now() + 5 * 60 * 1000;

    // Ensure owner profile doc exists
    await db.collection('users').doc(uid).set({
      uid,
      displayName,
      email,
      photoURL,
      updatedAt: FieldValue.serverTimestamp(),
    }, { merge: true });

    let code = '';
    for (let attempt = 0; attempt < 5; attempt++) {
      const candidate = String(crypto.randomInt(100000, 1000000));
      const ref = db.collection('pair_codes').doc(candidate);
      const snap = await ref.get();
      if (!snap.exists || snap.data().used || snap.data().expiresAtMs < Date.now()) {
        await ref.set({
          uid,
          purpose: 'mobile_auth',
          displayName,
          email,
          photoURL,
          accountLabel: maskEmail(email),
          expiresAtMs,
          used: false,
          createdAt: FieldValue.serverTimestamp(),
        });
        code = candidate;
        break;
      }
    }
    if (!code) return res.status(503).json({ error: 'Could not create sign-in code.' });
    res.json({ code, expiresAtMs });
  } catch (err) {
    console.error('mobile/handoff error:', err);
    res.status(500).json({ error: 'Failed to start mobile sign-in' });
  }
});

app.post('/api/mobile/exchange', async (req, res) => {
  try {
    const rawCode = cleanStr(req.body && req.body.code, 12).replace(/\D+/g, '');
    if (rawCode.length !== 6) {
      return res.status(400).json({ error: 'Enter the 6-digit sign-in code.' });
    }
    const codeRef = db.collection('pair_codes').doc(rawCode);
    const result = await db.runTransaction(async (tx) => {
      const snap = await tx.get(codeRef);
      if (!snap.exists) return { status: 404, error: 'Invalid code. Try signing in again.' };
      const data = snap.data();
      if (data.used) return { status: 409, error: 'This code was already used.' };
      if (Date.now() > Number(data.expiresAtMs || 0)) {
        return { status: 410, error: 'This code expired. Please sign in again.' };
      }

      const sessionId = 'mobile_' + crypto.randomBytes(6).toString('hex');
      const rawToken = crypto.randomBytes(32).toString('base64url');
      const tokenHash = sha256(rawToken);
      tx.update(codeRef, { used: true, usedAt: FieldValue.serverTimestamp(), deviceId: sessionId });
      tx.set(db.collection('device_tokens').doc(tokenHash), {
        uid: data.uid,
        role: 'mobile',
        deviceId: sessionId,
        deviceName: cleanStr(req.body && req.body.deviceName, 80, 'Android Phone'),
        revoked: false,
        createdAt: FieldValue.serverTimestamp(),
        lastSyncMs: Date.now(),
      });
      return {
        status: 200,
        token: rawToken,
        uid: data.uid,
        displayName: data.displayName || 'DriveLite User',
        email: data.email || data.accountLabel || '',
        photoURL: data.photoURL || '',
      };
    });
    if (result.status !== 200) return res.status(result.status).json({ error: result.error });
    res.json(result);
  } catch (err) {
    console.error('mobile/exchange error:', err);
    res.status(500).json({ error: 'Could not complete sign-in.' });
  }
});

app.get('/api/mobile/dashboard', verifyMobile, async (req, res) => {
  try {
    const uid = req.mobile.uid;
    const [profileSnap, tripsSnap, devicesSnap, placesSnap, odoSnap] = await Promise.all([
      db.collection('users').doc(uid).get(),
      db.collection('users').doc(uid).collection('trips').orderBy('startMs', 'desc').limit(200).get(),
      db.collection('users').doc(uid).collection('devices').get(),
      db.collection('users').doc(uid).collection('places').get(),
      db.collection('users').doc(uid).collection('meta').doc('odometer').get(),
    ]);

    const trips = [];
    tripsSnap.forEach((doc) => {
      const d = doc.data();
      trips.push({
        tripId: d.tripId || doc.id,
        title: d.title || 'Drive',
        date: d.date || '',
        tripNumber: Number(d.tripNumber) || 1,
        meters: Number(d.meters) || 0,
        startMs: Number(d.startMs) || 0,
        endMs: Number(d.endMs) || 0,
        avgKmh: Number(d.avgKmh) || 0,
        maxKmh: Number(d.maxKmh) || 0,
        startLat: Number(d.startLat) || 0,
        startLon: Number(d.startLon) || 0,
        endLat: Number(d.endLat) || 0,
        endLon: Number(d.endLon) || 0,
        startName: d.startName || '',
        endName: d.endName || '',
        routeJson: d.routeJson || '[]',
        deviceName: d.deviceName || 'Car Stereo',
      });
    });

    const devices = [];
    devicesSnap.forEach((doc) => {
      const d = doc.data();
      devices.push({
        deviceId: d.deviceId || doc.id,
        deviceName: d.deviceName || 'Car Stereo',
        lastSyncMs: Number(d.lastSyncMs) || 0,
      });
    });

    const places = [];
    placesSnap.forEach((doc) => {
      const d = doc.data();
      places.push({
        placeId: doc.id,
        label: d.label || '',
        address: d.address || '',
        lat: Number(d.lat) || 0,
        lon: Number(d.lon) || 0,
      });
    });

    // Compute live odometer: base reading + km from synced trips recorded after setAtMs
    let odo = odoSnap.exists ? odoSnap.data() : { baseKm: 0, setAtMs: 0, currentKm: 0, updatedAtMs: 0, source: '' };
    const setAt = Number(odo.setAtMs) || 0;
    if (setAt > 0) {
      let extraMeters = 0;
      for (const t of trips) {
        if (t.endMs > setAt && t.startMs >= setAt - 60_000) extraMeters += t.meters;
      }
      const computed = Number(Math.max(Number(odo.currentKm) || 0, (Number(odo.baseKm) || 0) + extraMeters / 1000).toFixed(2));
      odo = { ...odo, currentKm: computed };
    } else {
      let totalMeters = 0;
      for (const t of trips) totalMeters += t.meters;
      odo = { ...odo, currentKm: Number((totalMeters / 1000).toFixed(2)) };
    }

    const pData = profileSnap.exists ? profileSnap.data() : {};
    res.json({
      profile: {
        uid,
        displayName: pData.displayName || 'DriveLite User',
        email: pData.email || '',
        photoURL: pData.photoURL || '',
      },
      odometer: odo,
      trips,
      devices,
      places,
      serverTimeMs: Date.now(),
    });
  } catch (err) {
    console.error('mobile/dashboard error:', err);
    res.status(500).json({ error: 'Failed to load dashboard data.' });
  }
});

app.post('/api/mobile/odometer', verifyMobile, async (req, res) => {
  try {
    const uid = req.mobile.uid;
    const baseKm = clampNum(req.body && req.body.baseKm, 0, 9999999, -1);
    if (baseKm < 0) return res.status(400).json({ error: 'Invalid odometer reading' });
    const nowMs = Date.now();
    const odo = {
      baseKm: Number(baseKm.toFixed(2)),
      setAtMs: nowMs,
      currentKm: Number(baseKm.toFixed(2)),
      updatedAtMs: nowMs,
      source: 'mobile',
    };
    await db.collection('users').doc(uid).collection('meta').doc('odometer').set(odo, { merge: false });
    res.json({ ok: true, odometer: odo });
  } catch (err) {
    console.error('mobile/odometer error:', err);
    res.status(500).json({ error: 'Failed to update odometer' });
  }
});

app.post('/api/mobile/pair/create', verifyMobile, async (req, res) => {
  try {
    const uid = req.mobile.uid;
    const pSnap = await db.collection('users').doc(uid).get();
    const email = pSnap.exists ? (pSnap.data().email || '') : '';
    const displayName = pSnap.exists ? (pSnap.data().displayName || 'DriveLite User') : 'DriveLite User';
    const expiresAtMs = Date.now() + 10 * 60 * 1000;

    let code = '';
    for (let attempt = 0; attempt < 5; attempt++) {
      const candidate = String(crypto.randomInt(100000, 1000000));
      const ref = db.collection('pair_codes').doc(candidate);
      const snap = await ref.get();
      if (!snap.exists || snap.data().used || snap.data().expiresAtMs < Date.now()) {
        await ref.set({
          uid,
          purpose: 'stereo_pair',
          accountLabel: maskEmail(email),
          displayName,
          expiresAtMs,
          used: false,
          createdAt: FieldValue.serverTimestamp(),
        });
        code = candidate;
        break;
      }
    }
    if (!code) return res.status(503).json({ error: 'Could not allocate pairing code.' });
    res.json({ code, expiresAtMs });
  } catch (err) {
    console.error('mobile/pair/create error:', err);
    res.status(500).json({ error: 'Failed to generate pairing code.' });
  }
});

app.post('/api/mobile/devices/revoke', verifyMobile, async (req, res) => {
  try {
    const uid = req.mobile.uid;
    const deviceId = cleanStr(req.body && req.body.deviceId, 80);
    if (!deviceId) return res.status(400).json({ error: 'Missing deviceId' });
    const devRef = db.collection('users').doc(uid).collection('devices').doc(deviceId);
    const tokensSnap = await db.collection('device_tokens')
      .where('uid', '==', uid)
      .where('deviceId', '==', deviceId)
      .get();
    const batch = db.batch();
    tokensSnap.forEach((doc) => batch.delete(doc.ref));
    batch.delete(devRef);
    await batch.commit();
    res.json({ ok: true });
  } catch (err) {
    res.status(500).json({ error: 'Failed to unlink stereo.' });
  }
});

app.post('/api/mobile/trips/rename', verifyMobile, async (req, res) => {
  try {
    const uid = req.mobile.uid;
    const tripId = cleanStr(req.body && req.body.tripId, 80);
    const title = cleanStr(req.body && req.body.title, 80);
    if (!tripId || !title) return res.status(400).json({ error: 'Missing tripId or title' });
    await db.collection('users').doc(uid).collection('trips').doc(tripId).update({ title });
    res.json({ ok: true, title });
  } catch (err) {
    res.status(500).json({ error: 'Failed to rename trip.' });
  }
});

app.delete('/api/mobile/trips/:tripId', verifyMobile, async (req, res) => {
  try {
    const uid = req.mobile.uid;
    const tripId = cleanStr(req.params.tripId, 80);
    if (!tripId) return res.status(400).json({ error: 'Missing tripId' });
    const pin = cleanStr(req.headers['x-delete-pin'] || (req.query && req.query.pin) || '', 16);
    const pinHash = crypto.createHash('sha256').update(pin).digest('hex');
    if (pinHash !== 'f0536fd5fee13cab8a9b06742397d7a11cafcd4a45860ea46bf9a5b7bd2d029e') {
      return res.status(403).json({ error: 'Incorrect PIN. Trip was NOT deleted.' });
    }
    await db.collection('users').doc(uid).collection('trips').doc(tripId).delete();
    res.json({ ok: true });
  } catch (err) {
    res.status(500).json({ error: 'Failed to delete trip.' });
  }
});

app.post('/api/mobile/places', verifyMobile, async (req, res) => {
  try {
    const uid = req.mobile.uid;
    const label = cleanStr(req.body && req.body.label, 40);
    const address = cleanStr(req.body && req.body.address, 180);
    const lat = clampNum(req.body && req.body.lat, -90, 90, 0);
    const lon = clampNum(req.body && req.body.lon, -180, 180, 0);
    const tripId = cleanStr(req.body && req.body.tripId, 80);
    const which = cleanStr(req.body && req.body.which, 10);
    if (!label || !validCoord(lat, lon)) return res.status(400).json({ error: 'Invalid place label or coordinates.' });

    const docRef = await db.collection('users').doc(uid).collection('places').add({
      ownerId: uid,
      label,
      lat,
      lon,
      address: address || `${lat.toFixed(4)}, ${lon.toFixed(4)}`,
      createdAt: FieldValue.serverTimestamp(),
    });
    if (tripId && (which === 'start' || which === 'end')) {
      const field = which === 'start' ? 'startName' : 'endName';
      await db.collection('users').doc(uid).collection('trips').doc(tripId).update({ [field]: label });
    }
    res.json({ ok: true, placeId: docRef.id, label });
  } catch (err) {
    res.status(500).json({ error: 'Failed to save place.' });
  }
});

app.delete('/api/mobile/places/:placeId', verifyMobile, async (req, res) => {
  try {
    const uid = req.mobile.uid;
    const placeId = cleanStr(req.params.placeId, 80);
    await db.collection('users').doc(uid).collection('places').doc(placeId).delete();
    res.json({ ok: true });
  } catch (err) {
    res.status(500).json({ error: 'Failed to remove place.' });
  }
});

app.post('/api/mobile/logout', verifyMobile, async (req, res) => {
  try {
    await db.collection('device_tokens').doc(req.mobile.tokenHash).delete();
    res.json({ ok: true });
  } catch (err) {
    res.status(500).json({ error: 'Failed to sign out.' });
  }
});

app.get('/mobile-auth', (_req, res) => {
  res.sendFile(path.join(__dirname, 'public', 'mobile-auth.html'));
});

// Static Mobile Web App (PWA)
app.use(express.static(path.join(__dirname, 'public'), {
  index: 'index.html',
  maxAge: '1h',
}));

app.get('*', (_req, res) => {
  res.sendFile(path.join(__dirname, 'public', 'index.html'));
});

app.listen(PORT, '0.0.0.0', () => {
  console.log(`DriveLite Cloud Hub listening on :${PORT} (project=${PROJECT_ID}, db=${DATABASE_ID})`);
});
