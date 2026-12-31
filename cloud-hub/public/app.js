import { initializeApp } from 'https://www.gstatic.com/firebasejs/11.0.2/firebase-app.js';
import {
  getAuth,
  GoogleAuthProvider,
  signInWithPopup,
  signOut,
  onAuthStateChanged,
} from 'https://www.gstatic.com/firebasejs/11.0.2/firebase-auth.js';
import {
  getFirestore,
  collection,
  doc,
  addDoc,
  setDoc,
  updateDoc,
  deleteDoc,
  onSnapshot,
  orderBy,
  query,
  limit,
  serverTimestamp,
} from 'https://www.gstatic.com/firebasejs/11.0.2/firebase-firestore.js';

const OperationType = {
  CREATE: 'create',
  UPDATE: 'update',
  DELETE: 'delete',
  LIST: 'list',
  GET: 'get',
  WRITE: 'write',
};

let auth = null;
let db = null;
let currentUser = null;
let tripsData = [];
let devicesData = [];
let placesData = [];
let activeFilter = 'all';
let activeTrip = null;
let detailMap = null;
let pairTimer = null;
let unsubs = [];

const $ = (id) => document.getElementById(id);

function showError(msg, linkUrl) {
  const banner = $('error-banner');
  banner.textContent = msg;
  if (linkUrl) {
    banner.appendChild(document.createTextNode(' '));
    const a = document.createElement('a');
    a.href = linkUrl;
    a.target = '_blank';
    a.rel = 'noopener noreferrer';
    a.textContent = 'Open in Browser to Sign In';
    banner.appendChild(a);
  }
  banner.classList.remove('hidden');
}

function clearError() {
  $('error-banner').classList.add('hidden');
}

let toastTimer = null;
function toast(msg) {
  const el = $('toast');
  el.textContent = msg;
  el.classList.remove('hidden');
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => el.classList.add('hidden'), 2600);
}

function handleFirestoreError(error, operationType, path) {
  const u = auth ? auth.currentUser : null;
  const errInfo = {
    error: error instanceof Error ? error.message : String(error),
    operationType,
    path,
    authInfo: {
      userId: u ? u.uid : null,
      email: u ? u.email : null,
      emailVerified: u ? u.emailVerified : null,
      isAnonymous: u ? u.isAnonymous : null,
      tenantId: u ? u.tenantId : null,
      providerInfo: u ? (u.providerData || []).map((p) => ({ providerId: p.providerId, email: p.email })) : [],
    },
  };
  console.error('Firestore Error: ', JSON.stringify(errInfo));
  showError(`Sync error (${operationType}): ${errInfo.error}`);
}

function formatDateYmd(ms) {
  const d = new Date(ms);
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
}

function formatTime(ms) {
  return new Date(ms).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' });
}

function formatDateTime(ms) {
  const d = new Date(ms);
  const datePart = d.toLocaleDateString([], { month: 'short', day: 'numeric' });
  return `${datePart}, ${formatTime(ms)}`;
}

function formatDuration(startMs, endMs) {
  const mins = Math.max(0, Math.round((endMs - startMs) / 60000));
  if (mins < 60) return `${mins} min`;
  const h = Math.floor(mins / 60);
  const m = mins % 60;
  return m ? `${h}h ${m}m` : `${h}h`;
}

function formatCoord(lat, lon) {
  if (!Number.isFinite(lat) || !Number.isFinite(lon) || (Math.abs(lat) < 0.0001 && Math.abs(lon) < 0.0001)) {
    return 'Unknown location';
  }
  return `${lat.toFixed(4)}, ${lon.toFixed(4)}`;
}

function escapeHtml(s) {
  return String(s || '').replace(/[&<>"']/g, (c) => ({
    '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;',
  }[c]));
}

function cleanupListeners() {
  unsubs.forEach((u) => { try { u(); } catch (_) {} });
  unsubs = [];
}

function switchTab(tab) {
  ['trips', 'pair', 'places'].forEach((t) => {
    $(`view-${t}`).classList.toggle('hidden', t !== tab);
  });
  document.querySelectorAll('.nav-btn').forEach((b) => {
    b.classList.toggle('active', b.dataset.tab === tab);
  });
}

function renderUserArea(user) {
  const area = $('user-area');
  area.innerHTML = '';
  if (!user) {
    const btn = document.createElement('button');
    btn.className = 'btn btn-sm btn-primary';
    btn.textContent = 'Sign in';
    btn.onclick = doSignIn;
    area.appendChild(btn);
    return;
  }
  const chip = document.createElement('button');
  chip.className = 'user-chip';
  chip.onclick = () => switchTab('places');
  if (user.photoURL) {
    const img = document.createElement('img');
    img.src = user.photoURL;
    img.alt = '';
    img.referrerPolicy = 'no-referrer';
    chip.appendChild(img);
  } else {
    const av = document.createElement('div');
    av.className = 'user-avatar-fallback';
    av.textContent = (user.displayName || user.email || 'U')[0].toUpperCase();
    chip.appendChild(av);
  }
  const span = document.createElement('span');
  span.textContent = (user.displayName || 'Account').split(' ')[0];
  chip.appendChild(span);
  area.appendChild(chip);

  $('account-info').textContent = `Signed in as ${user.displayName || ''} (${user.email || ''})`;
}

function getFilteredTrips() {
  const now = Date.now();
  const todayStr = formatDateYmd(now);
  const weekAgo = now - 7 * 86400_000;
  const monthPrefix = todayStr.slice(0, 7);
  return tripsData.filter((t) => {
    if (activeFilter === 'today') return t.date === todayStr;
    if (activeFilter === 'week') return (t.startMs || 0) >= weekAgo;
    if (activeFilter === 'month') return (t.date || '').startsWith(monthPrefix);
    return true;
  });
}

function renderTrips() {
  const todayStr = formatDateYmd(Date.now());
  const todayTrips = tripsData.filter((t) => t.date === todayStr);
  const todayMeters = todayTrips.reduce((sum, t) => sum + (Number(t.meters) || 0), 0);
  const todayAvg = todayTrips.length
    ? todayTrips.reduce((sum, t) => sum + (Number(t.avgKmh) || 0), 0) / todayTrips.length
    : 0;
  const totalMeters = tripsData.reduce((sum, t) => sum + (Number(t.meters) || 0), 0);

  $('stat-today-km').innerHTML = `${(todayMeters / 1000).toFixed(1)}<span class="stat-unit">km</span>`;
  $('stat-today-avg').innerHTML = `${Math.round(todayAvg)}<span class="stat-unit">km/h</span>`;
  $('stat-total-trips').textContent = String(tripsData.length);
  $('stat-total-km').innerHTML = `${(totalMeters / 1000).toFixed(1)}<span class="stat-unit">km</span>`;

  const list = $('trips-list');
  const filtered = getFilteredTrips();
  if (filtered.length === 0) {
    list.innerHTML = `<div class="empty-state">
      <strong>No trips synced yet</strong><br/>
      Pair your car stereo in the <strong>Pair Stereo</strong> tab. As soon as the stereo connects to Wi-Fi, completed trips appear here automatically.
    </div>`;
    return;
  }

  list.innerHTML = '';
  for (const t of filtered) {
    const startLabel = t.startName || formatCoord(t.startLat, t.startLon);
    const endLabel = t.endName || formatCoord(t.endLat, t.endLon);
    const km = ((Number(t.meters) || 0) / 1000).toFixed(1);
    const card = document.createElement('div');
    card.className = 'trip-card';
    card.innerHTML = `
      <div class="trip-card-top">
        <div>
          <div class="trip-title">${escapeHtml(t.title || 'Drive')} <span style="display:inline-flex;align-items:center;gap:3px;font-size:10px;font-weight:700;color:#4ADE80;background:rgba(34,197,94,0.14);padding:2px 7px;border-radius:999px;vertical-align:middle;margin-left:5px;">✓ Synced</span></div>
          <div class="trip-date">${escapeHtml(formatDateTime(t.startMs))}</div>
        </div>
        <div class="trip-dist">${km}<span>km</span></div>
      </div>
      <div class="trip-mini-route">
        <div class="trip-mini-row"><span class="dot-start"></span><span class="trip-mini-text">${escapeHtml(startLabel)}</span></div>
        <div class="trip-mini-row"><span class="dot-end"></span><span class="trip-mini-text">${escapeHtml(endLabel)}</span></div>
      </div>
      <div class="trip-card-foot">
        <span>Avg <strong>${Math.round(Number(t.avgKmh) || 0)} km/h</strong></span>
        <span>Max <strong>${Math.round(Number(t.maxKmh) || 0)} km/h</strong></span>
        <span>${escapeHtml(formatDuration(t.startMs, t.endMs))}</span>
      </div>
    `;
    card.onclick = () => openTripDetail(t);
    list.appendChild(card);
  }
}

function renderDevices() {
  const el = $('devices-list');
  if (devicesData.length === 0) {
    el.innerHTML = '<div style="color:var(--muted);font-size:13px;">No stereos paired yet.</div>';
    return;
  }
  el.innerHTML = '';
  for (const d of devicesData) {
    const row = document.createElement('div');
    row.className = 'device-row';
    const lastSync = d.lastSyncMs > 0 ? `Last sync: ${formatDateTime(d.lastSyncMs)}` : 'Waiting for first Wi-Fi sync';
    row.innerHTML = `
      <div>
        <div style="font-weight:700;font-size:14px;">🚗 ${escapeHtml(d.deviceName || 'Car Stereo')}</div>
        <div style="font-size:12px;color:var(--muted);margin-top:2px;">${escapeHtml(lastSync)}</div>
      </div>
    `;
    const btn = document.createElement('button');
    btn.className = 'btn btn-sm btn-danger';
    btn.textContent = 'Unlink';
    btn.onclick = () => revokeDevice(d.deviceId);
    row.appendChild(btn);
    el.appendChild(row);
  }
  $('sync-subtitle').textContent = devicesData.length > 0
    ? `${devicesData.length} stereo paired · live sync`
    : 'Ready to pair your car stereo';
}

function renderPlaces() {
  const el = $('places-list');
  if (placesData.length === 0) {
    el.innerHTML = '<div style="color:var(--muted);font-size:13px;">No saved place nicknames yet.</div>';
    return;
  }
  el.innerHTML = '';
  for (const p of placesData) {
    const row = document.createElement('div');
    row.className = 'device-row';
    row.innerHTML = `
      <div>
        <div style="font-weight:700;font-size:14px;">📍 ${escapeHtml(p.label)}</div>
        <div style="font-size:12px;color:var(--muted);margin-top:2px;">${escapeHtml(p.address || formatCoord(p.lat, p.lon))}</div>
      </div>
    `;
    const btn = document.createElement('button');
    btn.className = 'btn btn-sm btn-danger';
    btn.textContent = 'Remove';
    btn.onclick = async () => {
      try {
        await deleteDoc(doc(db, 'users', currentUser.uid, 'places', p.id));
        toast('Removed place nickname');
      } catch (err) {
        handleFirestoreError(err, OperationType.DELETE, `users/${currentUser.uid}/places/${p.id}`);
      }
    };
    row.appendChild(btn);
    el.appendChild(row);
  }
}

function openTripDetail(t) {
  activeTrip = t;
  $('dt-title').textContent = t.title || 'Drive';
  $('dt-date').textContent = formatDateTime(t.startMs);
  $('dt-start-name').textContent = t.startName || formatCoord(t.startLat, t.startLon);
  $('dt-start-time').textContent = formatTime(t.startMs);
  $('dt-end-name').textContent = t.endName || formatCoord(t.endLat, t.endLon);
  $('dt-end-time').textContent = formatTime(t.endMs);
  $('dt-dist').innerHTML = `${((Number(t.meters) || 0) / 1000).toFixed(1)}<span>km</span>`;
  $('dt-avg').textContent = `${Math.round(Number(t.avgKmh) || 0)} km/h`;
  $('dt-max').textContent = `${Math.round(Number(t.maxKmh) || 0)} km/h`;
  $('dt-dur').textContent = formatDuration(t.startMs, t.endMs);

  const mapsLink = $('btn-dt-maps');
  if (Math.abs(t.startLat) > 0.0001 && Math.abs(t.endLat) > 0.0001) {
    mapsLink.href = `https://www.google.com/maps/dir/?api=1&origin=${t.startLat},${t.startLon}&destination=${t.endLat},${t.endLon}`;
    mapsLink.classList.remove('hidden');
  } else {
    mapsLink.classList.add('hidden');
  }

  $('detail-overlay').classList.remove('hidden');
  document.body.style.overflow = 'hidden';

  setTimeout(() => renderDetailMap(t), 60);
}

function renderDetailMap(t) {
  if (detailMap) {
    detailMap.remove();
    detailMap = null;
  }
  const mapEl = $('detail-map');
  if (!window.L) {
    mapEl.innerHTML = '<div style="height:100%;display:grid;place-items:center;color:var(--muted);font-size:13px;">Map unavailable offline</div>';
    return;
  }

  let points = [];
  try {
    const parsed = JSON.parse(t.routeJson || '[]');
    if (Array.isArray(parsed)) {
      points = parsed.filter((p) => Array.isArray(p) && p.length >= 2 && Number.isFinite(p[0]) && Number.isFinite(p[1]));
    }
  } catch (_) {}

  if (points.length === 0 && Math.abs(t.startLat) > 0.0001) {
    points.push([t.startLat, t.startLon]);
  }
  if (Math.abs(t.endLat) > 0.0001) {
    if (points.length === 0 || Math.hypot(points[points.length - 1][0] - t.endLat, points[points.length - 1][1] - t.endLon) > 0.00005) {
      points.push([t.endLat, t.endLon]);
    }
  }

  detailMap = L.map('detail-map', { zoomControl: false, attributionControl: true });
  L.tileLayer('https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png', {
    maxZoom: 18,
    attribution: '&copy; OpenStreetMap',
  }).addTo(detailMap);

  if (points.length >= 2) {
    L.polyline(points, { color: '#6366F1', weight: 9, opacity: 0.25, lineCap: 'round' }).addTo(detailMap);
    const poly = L.polyline(points, { color: '#6366F1', weight: 4.5, opacity: 0.95, lineCap: 'round' }).addTo(detailMap);
    const startIcon = L.divIcon({ className: '', html: '<div class="pin-marker start"></div>', iconSize: [16, 16], iconAnchor: [8, 8] });
    const endIcon = L.divIcon({ className: '', html: '<div class="pin-marker end"></div>', iconSize: [16, 16], iconAnchor: [8, 8] });
    L.marker(points[0], { icon: startIcon }).addTo(detailMap);
    L.marker(points[points.length - 1], { icon: endIcon }).addTo(detailMap);
    detailMap.fitBounds(poly.getBounds(), { padding: [36, 36] });
  } else if (points.length === 1) {
    const startIcon = L.divIcon({ className: '', html: '<div class="pin-marker start"></div>', iconSize: [16, 16], iconAnchor: [8, 8] });
    L.marker(points[0], { icon: startIcon }).addTo(detailMap);
    detailMap.setView(points[0], 14);
  } else {
    detailMap.setView([23.0225, 72.5714], 11);
  }
}

async function labelPlace(which) {
  if (!activeTrip || !currentUser) return;
  const lat = which === 'start' ? activeTrip.startLat : activeTrip.endLat;
  const lon = which === 'start' ? activeTrip.startLon : activeTrip.endLon;
  const currentName = which === 'start' ? activeTrip.startName : activeTrip.endName;
  if (!Number.isFinite(lat) || Math.abs(lat) < 0.0001) {
    toast('No GPS coordinate stored for this stop');
    return;
  }
  const label = prompt('Save a nickname for this location (e.g. Home, Office, Gym):', currentName || '');
  if (!label || !label.trim()) return;
  const cleanLabel = label.trim().slice(0, 40);
  try {
    await addDoc(collection(db, 'users', currentUser.uid, 'places'), {
      ownerId: currentUser.uid,
      label: cleanLabel,
      lat,
      lon,
      address: (currentName || formatCoord(lat, lon)).slice(0, 180),
      createdAt: serverTimestamp(),
    });
    const field = which === 'start' ? 'startName' : 'endName';
    await updateDoc(doc(db, 'users', currentUser.uid, 'trips', activeTrip.tripId), {
      [field]: cleanLabel,
    });
    activeTrip[field] = cleanLabel;
    $(which === 'start' ? 'dt-start-name' : 'dt-end-name').textContent = cleanLabel;
    toast(`Saved as "${cleanLabel}"`);
  } catch (err) {
    handleFirestoreError(err, OperationType.WRITE, `users/${currentUser.uid}/places`);
  }
}

async function generatePairCode() {
  if (!currentUser) return;
  const btn = $('btn-gen-code');
  btn.disabled = true;
  btn.textContent = 'Generating...';
  try {
    const idToken = await currentUser.getIdToken();
    const resp = await fetch('/api/pair/create', {
      method: 'POST',
      headers: { Authorization: `Bearer ${idToken}` },
    });
    const data = await resp.json();
    if (!resp.ok) throw new Error(data.error || 'Could not generate code');
    $('pair-code-area').classList.remove('hidden');
    $('pair-code-text').textContent = data.code;
    clearInterval(pairTimer);
    const updateExpiry = () => {
      const secs = Math.max(0, Math.round((data.expiresAtMs - Date.now()) / 1000));
      if (secs <= 0) {
        $('pair-code-expiry').textContent = 'Expired — tap Generate for a new code';
        clearInterval(pairTimer);
      } else {
        const m = Math.floor(secs / 60);
        const s = String(secs % 60).padStart(2, '0');
        $('pair-code-expiry').textContent = `Expires in ${m}:${s}`;
      }
    };
    updateExpiry();
    pairTimer = setInterval(updateExpiry, 1000);
    toast('Enter this code on your car stereo');
  } catch (err) {
    showError(err.message || 'Failed to generate pairing code');
  } finally {
    btn.disabled = false;
    btn.textContent = 'Generate New Pairing Code';
  }
}

async function revokeDevice(deviceId) {
  if (!currentUser || !confirm('Unlink this car stereo? It will stop syncing until paired again.')) return;
  try {
    const idToken = await currentUser.getIdToken();
    const resp = await fetch('/api/devices/revoke', {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        Authorization: `Bearer ${idToken}`,
      },
      body: JSON.stringify({ deviceId }),
    });
    if (!resp.ok) {
      const d = await resp.json();
      throw new Error(d.error || 'Failed to unlink');
    }
    toast('Stereo unlinked');
  } catch (err) {
    showError(err.message || 'Failed to unlink stereo');
  }
}

async function doSignIn() {
  clearError();
  const standaloneUrl = new URL(window.location.href);
  if (standaloneUrl.hostname === '127.0.0.1') {
    standaloneUrl.hostname = 'localhost';
    window.location.replace(standaloneUrl.toString());
    return;
  }
  if (window.self !== window.top) {
    $('auth-fallback-link').href = standaloneUrl.toString();
    $('auth-fallback').classList.remove('hidden');
    showError('Sign-in popup blocked inside preview.', standaloneUrl.toString());
    return;
  }
  try {
    await signInWithPopup(auth, new GoogleAuthProvider());
  } catch (err) {
    const code = err && err.code ? err.code : '';
    if (['auth/popup-blocked', 'auth/popup-closed-by-user', 'auth/cancelled-popup-request', 'auth/unauthorized-domain'].includes(code)) {
      $('auth-fallback-link').href = standaloneUrl.toString();
      $('auth-fallback').classList.remove('hidden');
      showError(`Sign-in could not complete (${code}).`, standaloneUrl.toString());
    } else {
      showError(`Sign-in failed: ${err.message || err}`);
    }
  }
}

function attachUserListeners(user) {
  cleanupListeners();
  const uid = user.uid;

  // Save/refresh owner profile
  setDoc(doc(db, 'users', uid), {
    uid,
    displayName: (user.displayName || 'DriveLite User').slice(0, 100),
    email: user.email || '',
    photoURL: user.photoURL || '',
    updatedAt: serverTimestamp(),
  }, { merge: true }).catch((err) => handleFirestoreError(err, OperationType.WRITE, `users/${uid}`));

  unsubs.push(onSnapshot(
    query(collection(db, 'users', uid, 'trips'), orderBy('startMs', 'desc'), limit(200)),
    (snap) => {
      tripsData = snap.docs.map((d) => ({ id: d.id, ...d.data() }));
      renderTrips();
    },
    (err) => handleFirestoreError(err, OperationType.LIST, `users/${uid}/trips`)
  ));

  unsubs.push(onSnapshot(
    collection(db, 'users', uid, 'devices'),
    (snap) => {
      devicesData = snap.docs.map((d) => ({ id: d.id, ...d.data() }));
      renderDevices();
    },
    (err) => handleFirestoreError(err, OperationType.LIST, `users/${uid}/devices`)
  ));

  unsubs.push(onSnapshot(
    collection(db, 'users', uid, 'places'),
    (snap) => {
      placesData = snap.docs.map((d) => ({ id: d.id, ...d.data() }));
      renderPlaces();
    },
    (err) => handleFirestoreError(err, OperationType.LIST, `users/${uid}/places`)
  ));
}

function wireUi() {
  $('btn-header-signin').onclick = doSignIn;
  $('btn-hero-signin').onclick = doSignIn;
  $('btn-signout').onclick = () => signOut(auth);
  $('btn-gen-code').onclick = generatePairCode;

  document.querySelectorAll('.nav-btn').forEach((btn) => {
    btn.onclick = () => switchTab(btn.dataset.tab);
  });
  document.querySelectorAll('.pill').forEach((pill) => {
    pill.onclick = () => {
      document.querySelectorAll('.pill').forEach((p) => p.classList.remove('active'));
      pill.classList.add('active');
      activeFilter = pill.dataset.filter;
      renderTrips();
    };
  });

  $('btn-detail-back').onclick = () => {
    $('detail-overlay').classList.add('hidden');
    document.body.style.overflow = '';
  };
  $('dt-start-wrap').onclick = () => labelPlace('start');
  $('dt-end-wrap').onclick = () => labelPlace('end');

  $('btn-dt-rename').onclick = async () => {
    if (!activeTrip || !currentUser) return;
    const next = prompt('Trip title:', activeTrip.title || '');
    if (!next || !next.trim()) return;
    const title = next.trim().slice(0, 80);
    try {
      await updateDoc(doc(db, 'users', currentUser.uid, 'trips', activeTrip.tripId), { title });
      activeTrip.title = title;
      $('dt-title').textContent = title;
      toast('Trip renamed');
    } catch (err) {
      handleFirestoreError(err, OperationType.UPDATE, `users/${currentUser.uid}/trips/${activeTrip.tripId}`);
    }
  };

  $('btn-dt-delete').onclick = async () => {
    if (!activeTrip || !currentUser || !confirm('Delete this trip permanently?')) return;
    try {
      await deleteDoc(doc(db, 'users', currentUser.uid, 'trips', activeTrip.tripId));
      $('detail-overlay').classList.add('hidden');
      document.body.style.overflow = '';
      toast('Trip deleted');
    } catch (err) {
      handleFirestoreError(err, OperationType.DELETE, `users/${currentUser.uid}/trips/${activeTrip.tripId}`);
    }
  };

  $('btn-dt-share').onclick = async () => {
    if (!activeTrip) return;
    const km = ((Number(activeTrip.meters) || 0) / 1000).toFixed(1);
    const text = `${activeTrip.title || 'Drive'} (${formatDateTime(activeTrip.startMs)})\n`
      + `From: ${activeTrip.startName || formatCoord(activeTrip.startLat, activeTrip.startLon)}\n`
      + `To: ${activeTrip.endName || formatCoord(activeTrip.endLat, activeTrip.endLon)}\n`
      + `Distance: ${km} km · Avg: ${Math.round(Number(activeTrip.avgKmh) || 0)} km/h · Max: ${Math.round(Number(activeTrip.maxKmh) || 0)} km/h · Duration: ${formatDuration(activeTrip.startMs, activeTrip.endMs)}`;
    try {
      if (navigator.share) {
        await navigator.share({ title: activeTrip.title || 'DriveLite Trip', text });
      } else {
        await navigator.clipboard.writeText(text);
        toast('Trip summary copied!');
      }
    } catch (_) {}
  };
}

async function boot() {
  if ('serviceWorker' in navigator) {
    navigator.serviceWorker.register('/sw.js').catch(() => {});
  }
  wireUi();

  const standaloneUrl = new URL(window.location.href);
  if (standaloneUrl.hostname === '127.0.0.1') {
    standaloneUrl.hostname = 'localhost';
    window.location.replace(standaloneUrl.toString());
    return;
  }

  try {
    const resp = await fetch('/firebase-config.json', { cache: 'no-store' });
    const cfg = await resp.json();
    if (!resp.ok || !cfg.apiKey) throw new Error(cfg.error || 'Missing Firebase config');

    const app = initializeApp(cfg);
    auth = getAuth(app);
    db = getFirestore(app, cfg.firestoreDatabaseId);

    onAuthStateChanged(auth, (user) => {
      currentUser = user;
      renderUserArea(user);
      if (user) {
        clearError();
        $('view-welcome').classList.add('hidden');
        $('bottom-nav').classList.remove('hidden');
        switchTab('trips');
        attachUserListeners(user);
      } else {
        cleanupListeners();
        tripsData = [];
        devicesData = [];
        placesData = [];
        $('bottom-nav').classList.add('hidden');
        ['trips', 'pair', 'places'].forEach((t) => $(`view-${t}`).classList.add('hidden'));
        $('view-welcome').classList.remove('hidden');
        $('sync-subtitle').textContent = 'Car stereo trip & route hub';
      }
    });
  } catch (err) {
    showError(`Failed to initialize DriveLite Cloud Hub: ${err.message || err}`);
  }
}

boot();
