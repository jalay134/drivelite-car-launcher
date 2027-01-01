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
let odometerData = { baseKm: 0, setAtMs: 0, currentKm: 0, updatedAtMs: 0, source: '' };
let activeFilter = 'all';
let searchQuery = '';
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
  const errMsg = error instanceof Error ? error.message : String(error);
  console.error('Firestore Error:', operationType, path, errMsg);
  showError(`Sync error (${operationType}): ${errMsg}`);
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

function truncateText(str, max) {
  const s = String(str || '').trim();
  return s.length > max ? `${s.slice(0, max - 1)}…` : s;
}

function getInitials(name, email) {
  const src = (name || email || 'D').trim();
  const parts = src.split(/\s+/);
  if (parts.length >= 2) return `${parts[0][0]}${parts[1][0]}`.toUpperCase();
  return src[0].toUpperCase();
}

function effectiveOdometerKm() {
  if (odometerData && (Number(odometerData.setAtMs) > 0 || Number(odometerData.currentKm) > 0)) {
    const base = Number(odometerData.baseKm) || 0;
    const setAt = Number(odometerData.setAtMs) || 0;
    if (setAt > 0) {
      let extraMeters = 0;
      for (const t of tripsData) {
        if ((Number(t.endMs) || 0) > setAt && (Number(t.startMs) || 0) >= setAt - 60000) {
          extraMeters += Number(t.meters) || 0;
        }
      }
      return Math.max(Number(odometerData.currentKm) || 0, base + extraMeters / 1000);
    }
    return Number(odometerData.currentKm) || 0;
  }
  const totalMeters = tripsData.reduce((s, t) => s + (Number(t.meters) || 0), 0);
  return totalMeters / 1000;
}

function styledOdometerHtml(km) {
  const whole = Math.max(0, Math.round(km));
  const full = String(whole).padStart(6, '0');
  let firstNonZero = full.length - 1;
  for (let i = 0; i < full.length; i++) {
    if (full[i] !== '0') {
      firstNonZero = i;
      break;
    }
  }
  const zeros = full.slice(0, firstNonZero);
  const bright = full.slice(firstNonZero);
  return (zeros ? `<span class="odo-zero">${zeros}</span>` : '') + `<span class="odo-active">${bright}</span>`;
}

function cleanupListeners() {
  unsubs.forEach((u) => { try { u(); } catch (_) {} });
  unsubs = [];
}

function switchTab(tab) {
  ['home', 'trips', 'pair', 'places'].forEach((t) => {
    $(`view-${t}`).classList.toggle('hidden', t !== tab);
  });
  document.querySelectorAll('.nav-btn').forEach((b) => {
    b.classList.toggle('active', b.dataset.tab === tab);
  });
  if (tab === 'home') renderHome();
}

function computeSyncStatus() {
  if (!devicesData.length) {
    return { text: 'Stereo Not Paired', color: 'var(--red)', dot: '#FF5A5F', syncedOk: false };
  }
  let latest = 0;
  for (const d of devicesData) {
    if ((Number(d.lastSyncMs) || 0) > latest) latest = Number(d.lastSyncMs);
  }
  if (latest > 0) {
    const mins = Math.max(0, Math.floor((Date.now() - latest) / 60000));
    let text = 'Connected · Synced just now';
    if (mins >= 60) text = `Synced · ${formatTime(latest)}`;
    else if (mins >= 2) text = `Connected · Synced ${mins}m ago`;
    return { text, color: 'var(--green)', dot: '#22E58B', syncedOk: true };
  }
  return { text: 'Stereo Paired · Waiting for Wi-Fi', color: 'var(--amber)', dot: '#FBBF24', syncedOk: false };
}

function renderUserArea(user) {
  const av = $('btn-home-avatar');
  if (!user) {
    av.textContent = 'D';
    return;
  }
  if (user.photoURL) {
    av.innerHTML = `<img src="${escapeHtml(user.photoURL)}" alt="" referrerpolicy="no-referrer" />`;
  } else {
    av.textContent = getInitials(user.displayName, user.email);
  }
  $('account-name').textContent = user.displayName || 'DriveLite Driver';
  $('account-email').textContent = user.email || '';
}

function renderAvgSpeedGauge(avgKmh, labelText) {
  const svg = $('avg-speed-gauge');
  const cx = 80;
  const cy = 84;
  const r = 64;
  const startDeg = 144;
  const totalSweep = 252;
  const maxScale = 120;
  const frac = Math.min(1, Math.max(0, avgKmh / maxScale));

  const polar = (deg, radius) => {
    const rad = (deg * Math.PI) / 180;
    return [cx + Math.cos(rad) * radius, cy + Math.sin(rad) * radius];
  };

  const arcPath = (sweep) => {
    const [x1, y1] = polar(startDeg, r);
    const [x2, y2] = polar(startDeg + sweep, r);
    const largeArc = sweep > 180 ? 1 : 0;
    return `M ${x1.toFixed(2)} ${y1.toFixed(2)} A ${r} ${r} 0 ${largeArc} 1 ${x2.toFixed(2)} ${y2.toFixed(2)}`;
  };

  let ticks = '';
  const tickCount = 34;
  for (let i = 0; i <= tickCount; i++) {
    const t = i / tickCount;
    const deg = startDeg + t * totalSweep;
    const major = i % 5 === 0;
    const [x1, y1] = polar(deg, r - (major ? 10.5 : 7));
    const [x2, y2] = polar(deg, r - 3.5);
    const active = avgKmh > 0.5 && t <= frac;
    ticks += `<line x1="${x1.toFixed(1)}" y1="${y1.toFixed(1)}" x2="${x2.toFixed(1)}" y2="${y2.toFixed(1)}" stroke="${active ? '#60C8FF' : '#4F6987'}" stroke-width="${active ? 1.5 : 1.1}" />`;
  }

  let activeArc = '';
  if (avgKmh > 0.5) {
    const sweep = Math.max(8, totalSweep * frac);
    const p = arcPath(sweep);
    activeArc = `
      <path d="${p}" fill="none" stroke="rgba(46,168,255,0.22)" stroke-width="8" stroke-linecap="round" />
      <path d="${p}" fill="none" stroke="#2EA8FF" stroke-width="3.2" stroke-linecap="round" />
    `;
  }

  svg.innerHTML = `
    <defs>
      <linearGradient id="ringSilver" x1="0%" y1="100%" x2="100%" y2="0%">
        <stop offset="0%" stop-color="#3A516B" />
        <stop offset="35%" stop-color="#B0C4DA" />
        <stop offset="65%" stop-color="#DCE7F5" />
        <stop offset="100%" stop-color="#4A6482" />
      </linearGradient>
    </defs>
    <circle cx="${cx}" cy="${cy}" r="${r - 3}" fill="rgba(12,35,64,0.22)" />
    <path d="${arcPath(totalSweep)}" fill="none" stroke="url(#ringSilver)" stroke-width="2.6" stroke-linecap="round" />
    ${ticks}
    ${activeArc}
    <text x="${cx}" y="${cy - 4}" text-anchor="middle" fill="#F8FAFC" font-size="34" font-weight="300">${Math.round(avgKmh)}</text>
    <text x="${cx}" y="${cy + 15}" text-anchor="middle" fill="#B6CAE0" font-size="12">km/h</text>
    <text x="${cx}" y="${cy + 32}" text-anchor="middle" fill="#DCE7F5" font-size="12.5">${escapeHtml(labelText)}</text>
  `;
}

function renderHeroRoad(latestTrip) {
  const svg = $('hero-road-svg');
  const hasTrip = Boolean(latestTrip);
  const topLabel = hasTrip
    ? truncateText(latestTrip.endName || formatCoord(latestTrip.endLat, latestTrip.endLon), 30)
    : 'Pair stereo to see latest route';
  const midLabel = hasTrip
    ? truncateText(`${latestTrip.title || 'Drive'} · ${((Number(latestTrip.meters) || 0) / 1000).toFixed(1)} km · Avg ${Math.round(Number(latestTrip.avgKmh) || 0)} km/h`, 32)
    : 'Auto-syncs on Wi-Fi';
  const startLabel = hasTrip
    ? truncateText(latestTrip.startName || formatCoord(latestTrip.startLat, latestTrip.startLon), 28)
    : 'Tap to open Trip Log';

  svg.innerHTML = `
    <defs>
      <linearGradient id="laneGrad" x1="0" y1="1" x2="0" y2="0">
        <stop offset="0%" stop-color="rgba(59,86,119,0)" />
        <stop offset="45%" stop-color="rgba(73,106,142,0.52)" />
        <stop offset="100%" stop-color="rgba(43,72,104,0)" />
      </linearGradient>
      <linearGradient id="routeGlow" x1="1" y1="1" x2="0" y2="0">
        <stop offset="0%" stop-color="rgba(30,136,229,0)" />
        <stop offset="35%" stop-color="rgba(46,168,255,0.20)" />
        <stop offset="100%" stop-color="rgba(56,189,248,0.34)" />
      </linearGradient>
      <linearGradient id="routeMid" x1="1" y1="1" x2="0" y2="0">
        <stop offset="0%" stop-color="rgba(21,101,192,0.06)" />
        <stop offset="30%" stop-color="#1E90FF" />
        <stop offset="100%" stop-color="#38BDF8" />
      </linearGradient>
      <linearGradient id="routeCore" x1="1" y1="1" x2="0" y2="0">
        <stop offset="0%" stop-color="rgba(56,189,248,0)" />
        <stop offset="45%" stop-color="#7DD3FC" />
        <stop offset="100%" stop-color="#E0F2FE" />
      </linearGradient>
    </defs>

    <!-- Perspective highway lane lines -->
    <line x1="34" y1="312" x2="144" y2="112" stroke="url(#laneGrad)" stroke-width="1.6" stroke-linecap="round" />
    <line x1="426" y1="312" x2="316" y2="112" stroke="url(#laneGrad)" stroke-width="1.6" stroke-linecap="round" />

    <!-- Glowing electric-blue S-curve route ascending from car -->
    <path d="M 378 216 C 350 198, 344 176, 314 156 C 296 144, 274 128, 246 112 C 194 94, 178 78, 166 52"
          fill="none" stroke="url(#routeGlow)" stroke-width="16" stroke-linecap="round" />
    <path d="M 378 216 C 350 198, 344 176, 314 156 C 296 144, 274 128, 246 112 C 194 94, 178 78, 166 52"
          fill="none" stroke="url(#routeMid)" stroke-width="6.5" stroke-linecap="round" />
    <path d="M 378 216 C 350 198, 344 176, 314 156 C 296 144, 274 128, 246 112 C 194 94, 178 78, 166 52"
          fill="none" stroke="url(#routeCore)" stroke-width="2" stroke-linecap="round" />

    <!-- Start node -->
    <ellipse cx="322" cy="162" rx="12" ry="4.5" fill="rgba(34,117,197,0.38)" />
    <ellipse cx="322" cy="162" rx="7.5" ry="2.8" fill="#2EA8FF" />
    <text x="339" y="166" fill="#6B85A3" font-size="11.5">${escapeHtml(startLabel)}</text>

    <!-- Mid node -->
    <ellipse cx="246" cy="112" rx="13" ry="5" fill="rgba(43,138,217,0.42)" />
    <ellipse cx="246" cy="112" rx="8.5" ry="3.2" fill="#56C2FF" />
    <text x="264" y="109" fill="${hasTrip ? '#9EB4CE' : '#728BA8'}" font-size="12">${escapeHtml(midLabel)}</text>

    <!-- Top destination pin -->
    <ellipse cx="166" cy="52" rx="13" ry="5" fill="rgba(43,138,217,0.45)" />
    <ellipse cx="166" cy="52" rx="8.5" ry="3.2" fill="#56C2FF" />
    <path d="M 166 50 Q 155 41 157 33 A 9 9 0 1 1 175 33 Q 177 41 166 50 Z"
          fill="#0A2442" stroke="#38BDF8" stroke-width="2.2" />
    <circle cx="166" cy="34" r="2.8" fill="#38BDF8" />
    <text x="184" y="38" fill="${hasTrip ? '#C5D6EA' : '#8AA3BF'}" font-size="12.5">${escapeHtml(topLabel)}</text>
  `;
}

function renderHome() {
  const status = computeSyncStatus();
  const sub = $('sync-subtitle');
  sub.textContent = status.text;
  sub.style.color = status.color;
  $('fab-status-dot').style.background = status.dot;
  $('account-sync-pill').textContent = status.text;
  $('account-sync-pill').style.color = status.color;

  const todayStr = formatDateYmd(Date.now());
  const todayTrips = tripsData.filter((t) => t.date === todayStr);
  const todayMeters = todayTrips.reduce((s, t) => s + (Number(t.meters) || 0), 0);
  const todayAvg = todayTrips.length
    ? todayTrips.reduce((s, t) => s + (Number(t.avgKmh) || 0), 0) / todayTrips.length
    : 0;
  const todayMax = todayTrips.reduce((m, t) => Math.max(m, Number(t.maxKmh) || 0), 0);
  const latestTrip = tripsData.length > 0 ? tripsData[0] : null;

  $('home-today-km').textContent = (todayMeters / 1000).toFixed(1);
  $('home-today-meta').textContent = `${todayTrips.length} ${todayTrips.length === 1 ? 'trip' : 'trips'}${todayMax > 1 ? ` · Max ${Math.round(todayMax)}` : ''}`;

  const odoKm = effectiveOdometerKm();
  const odoHtml = styledOdometerHtml(odoKm);
  $('home-odo-digits').innerHTML = odoHtml;
  $('garage-odo-digits').innerHTML = odoHtml;
  $('home-odo-hint').textContent = Number(odometerData.setAtMs) > 0
    ? 'Auto-updates from trips · Tap to edit'
    : 'Tap to set dashboard reading';

  const hasPaired = devicesData.length > 0;
  const hasTrips = tripsData.length > 0;
  $('ico-stat-cloud').classList.toggle('active', status.syncedOk || hasTrips);
  $('ico-stat-stereo').classList.toggle('active', hasPaired);
  $('ico-stat-gps').classList.toggle('active', hasTrips);
  $('ico-stat-car').classList.add('active');

  const gaugeVal = todayTrips.length ? todayAvg : (latestTrip ? Number(latestTrip.avgKmh) || 0 : 0);
  const gaugeLbl = todayTrips.length ? 'Avg Speed' : (latestTrip ? 'Last Avg' : 'Avg Speed');
  renderAvgSpeedGauge(gaugeVal, gaugeLbl);
  renderHeroRoad(latestTrip);
}

function getFilteredTrips() {
  const now = Date.now();
  const todayStr = formatDateYmd(now);
  const weekAgo = now - 7 * 86400_000;
  const monthPrefix = todayStr.slice(0, 7);
  return tripsData.filter((t) => {
    if (activeFilter === 'today' && t.date !== todayStr) return false;
    if (activeFilter === 'week' && (t.startMs || 0) < weekAgo) return false;
    if (activeFilter === 'month' && !(t.date || '').startsWith(monthPrefix)) return false;
    if (searchQuery) {
      const hay = `${t.title || ''} ${t.startName || ''} ${t.endName || ''}`.toLowerCase();
      if (!hay.includes(searchQuery)) return false;
    }
    return true;
  });
}

function renderTrips() {
  const list = $('trips-list');
  const filtered = getFilteredTrips();
  if (filtered.length === 0) {
    list.innerHTML = `<div class="empty-state">
      <strong>No trips synced yet</strong>
      Pair your car stereo in the Garage tab. Every drive syncs here automatically on Wi-Fi.
      <div style="margin-top:14px;"><button class="btn btn-sm btn-tonal" id="btn-empty-pair">Pair Stereo</button></div>
    </div>`;
    const btn = $('btn-empty-pair');
    if (btn) btn.onclick = () => switchTab('pair');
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
          <div class="trip-title">${escapeHtml(t.title || 'Drive')} <span class="sync-badge">✓ Synced</span></div>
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
    el.innerHTML = '<p style="margin-top:6px;">No car stereos paired yet.</p>';
  } else {
    el.innerHTML = '';
    for (const d of devicesData) {
      const row = document.createElement('div');
      row.className = 'device-row';
      const lastSync = d.lastSyncMs > 0 ? `Last sync: ${formatDateTime(d.lastSyncMs)}` : 'Waiting for Wi-Fi sync';
      row.innerHTML = `
        <div>
          <div style="font-weight:700;font-size:14.5px;">${escapeHtml(d.deviceName || 'Car Stereo')}</div>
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
  }
  renderHome();
}

function renderPlaces() {
  const el = $('places-list');
  if (placesData.length === 0) {
    el.innerHTML = '<p>No saved place nicknames yet.</p>';
    return;
  }
  el.innerHTML = '';
  for (const p of placesData) {
    const row = document.createElement('div');
    row.className = 'device-row';
    row.innerHTML = `
      <div>
        <div style="font-weight:700;font-size:14.5px;">${escapeHtml(p.label)}</div>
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

async function fetchOdometer(showFeedback) {
  if (!currentUser) return;
  const fab = $('btn-home-sync');
  if (showFeedback) fab.classList.add('spinning');
  try {
    const idToken = await currentUser.getIdToken();
    const resp = await fetch('/api/odometer', {
      headers: { Authorization: `Bearer ${idToken}` },
      cache: 'no-store',
    });
    const data = await resp.json();
    if (resp.ok && data && data.odometer) {
      odometerData = data.odometer;
      renderHome();
      if (showFeedback) toast(`Synced · ${tripsData.length} trips`);
    }
  } catch (err) {
    if (showFeedback) toast('Offline — showing cached data');
  } finally {
    if (showFeedback) setTimeout(() => fab.classList.remove('spinning'), 350);
  }
}

function openOdoModal() {
  const cur = effectiveOdometerKm();
  $('odo-input').value = cur > 0 ? String(Math.round(cur)) : '';
  $('odo-modal').classList.remove('hidden');
  setTimeout(() => $('odo-input').focus(), 60);
}

async function saveOdometerReading() {
  if (!currentUser) return;
  const val = Number(String($('odo-input').value || '').trim());
  if (!Number.isFinite(val) || val < 0 || val > 9999999) {
    toast('Enter a valid km reading');
    return;
  }
  const btn = $('btn-odo-save');
  btn.disabled = true;
  btn.textContent = 'Saving...';
  try {
    const idToken = await currentUser.getIdToken();
    const resp = await fetch('/api/odometer', {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        Authorization: `Bearer ${idToken}`,
      },
      body: JSON.stringify({ baseKm: val }),
    });
    const data = await resp.json();
    if (!resp.ok) throw new Error(data.error || 'Failed to update odometer');
    if (data.odometer) odometerData = data.odometer;
    $('odo-modal').classList.add('hidden');
    renderHome();
    toast('Odometer updated & synced!');
  } catch (err) {
    toast(err.message || 'Could not update odometer');
  } finally {
    btn.disabled = false;
    btn.textContent = 'Save & Sync';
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

  if (points.length === 0 && Math.abs(t.startLat) > 0.0001) points.push([t.startLat, t.startLon]);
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
    L.polyline(points, { color: '#2EA8FF', weight: 10, opacity: 0.25, lineCap: 'round' }).addTo(detailMap);
    const poly = L.polyline(points, { color: '#38BDF8', weight: 4.5, opacity: 0.95, lineCap: 'round' }).addTo(detailMap);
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
    await updateDoc(doc(db, 'users', currentUser.uid, 'trips', activeTrip.tripId), { [field]: cleanLabel });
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
        $('pair-code-expiry').textContent = `Valid for ${m}:${s}`;
      }
    };
    updateExpiry();
    pairTimer = setInterval(updateExpiry, 1000);
    toast('Enter this code on your car stereo');
  } catch (err) {
    showError(err.message || 'Failed to generate pairing code');
  } finally {
    btn.disabled = false;
    btn.textContent = 'Generate New Code';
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

  setDoc(doc(db, 'users', uid), {
    uid,
    displayName: (user.displayName || 'DriveLite User').slice(0, 100),
    email: user.email || '',
    photoURL: user.photoURL || '',
    updatedAt: serverTimestamp(),
  }, { merge: true }).catch((err) => handleFirestoreError(err, OperationType.WRITE, `users/${uid}`));

  fetchOdometer(false);

  unsubs.push(onSnapshot(
    query(collection(db, 'users', uid, 'trips'), orderBy('startMs', 'desc'), limit(200)),
    (snap) => {
      tripsData = snap.docs.map((d) => ({ id: d.id, ...d.data() }));
      renderTrips();
      renderHome();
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
  $('btn-hero-signin').onclick = doSignIn;
  $('btn-signout').onclick = () => signOut(auth);
  $('btn-gen-code').onclick = generatePairCode;

  $('btn-home-avatar').onclick = () => switchTab('places');
  $('btn-home-gear').onclick = () => switchTab('places');
  $('card-today-btn').onclick = () => switchTab('trips');
  $('card-odo-btn').onclick = openOdoModal;
  $('btn-garage-odo').onclick = openOdoModal;
  $('btn-home-sync').onclick = () => fetchOdometer(true);
  $('btn-trips-refresh').onclick = () => fetchOdometer(true);
  $('btn-garage-refresh').onclick = () => fetchOdometer(true);

  $('hero-road-btn').onclick = () => {
    if (tripsData.length > 0) openTripDetail(tripsData[0]);
    else switchTab('pair');
  };

  $('btn-odo-cancel').onclick = () => $('odo-modal').classList.add('hidden');
  $('btn-odo-save').onclick = saveOdometerReading;
  $('odo-modal').onclick = (e) => {
    if (e.target.id === 'odo-modal') $('odo-modal').classList.add('hidden');
  };
  $('odo-input').addEventListener('keydown', (e) => {
    if (e.key === 'Enter') saveOdometerReading();
  });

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

  $('trips-search').addEventListener('input', (e) => {
    searchQuery = String(e.target.value || '').trim().toLowerCase();
    renderTrips();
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

  const ACTION_PIN_SHA256 = 'f0536fd5fee13cab8a9b06742397d7a11cafcd4a45860ea46bf9a5b7bd2d029e';
  async function verifyActionPinWeb(pin) {
    const data = new TextEncoder().encode(String(pin || '').trim());
    const buf = await crypto.subtle.digest('SHA-256', data);
    const hex = Array.from(new Uint8Array(buf)).map((b) => b.toString(16).padStart(2, '0')).join('');
    return hex === ACTION_PIN_SHA256;
  }

  $('btn-dt-delete').onclick = () => {
    if (!activeTrip || !currentUser) return;
    $('pin-modal-msg').textContent = `Enter your 6-digit PIN to permanently delete "${activeTrip.title || 'this trip'}".`;
    $('pin-input').value = '';
    $('pin-modal').classList.remove('hidden');
    setTimeout(() => $('pin-input').focus(), 60);
  };

  $('btn-pin-cancel').onclick = () => $('pin-modal').classList.add('hidden');
  $('pin-modal').onclick = (e) => {
    if (e.target.id === 'pin-modal') $('pin-modal').classList.add('hidden');
  };

  async function confirmPinDelete() {
    if (!activeTrip || !currentUser) return;
    const pin = String($('pin-input').value || '').trim();
    const ok = await verifyActionPinWeb(pin);
    if (!ok) {
      toast('Incorrect PIN. Trip was NOT deleted.');
      $('pin-input').value = '';
      $('pin-input').focus();
      return;
    }
    try {
      await deleteDoc(doc(db, 'users', currentUser.uid, 'trips', activeTrip.tripId));
      $('pin-modal').classList.add('hidden');
      $('detail-overlay').classList.add('hidden');
      document.body.style.overflow = '';
      toast('Trip deleted');
    } catch (err) {
      handleFirestoreError(err, OperationType.DELETE, `users/${currentUser.uid}/trips/${activeTrip.tripId}`);
    }
  }

  $('btn-pin-confirm').onclick = confirmPinDelete;
  $('pin-input').addEventListener('keydown', (e) => {
    if (e.key === 'Enter') confirmPinDelete();
  });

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
        switchTab('home');
        attachUserListeners(user);
      } else {
        cleanupListeners();
        tripsData = [];
        devicesData = [];
        placesData = [];
        odometerData = { baseKm: 0, setAtMs: 0, currentKm: 0, updatedAtMs: 0, source: '' };
        $('bottom-nav').classList.add('hidden');
        ['home', 'trips', 'pair', 'places'].forEach((t) => $(`view-${t}`).classList.add('hidden'));
        $('view-welcome').classList.remove('hidden');
      }
    });
  } catch (err) {
    showError(`Failed to initialize DriveLite Cloud Hub: ${err.message || err}`);
  }
}

boot();
