const API = "";
let token = localStorage.getItem("parentcare_token") || "";
let map, marker;
let ws;
let childrenCache = [];

const $ = (s) => document.querySelector(s);

function show(el) { el.classList.remove("hidden"); }
function hide(el) { el.classList.add("hidden"); }

function authHeaders() {
  return { Authorization: `Bearer ${token}`, "Content-Type": "application/json" };
}

async function api(path, opts = {}) {
  const res = await fetch(API + path, opts);
  const data = await res.json().catch(() => ({}));
  if (!res.ok) throw new Error(data.detail || data.message || res.statusText);
  return data;
}

function fmtTime(ts) {
  if (!ts) return "—";
  return new Date(ts * 1000).toLocaleString("id-ID");
}

function fmtDuration(sec) {
  const m = Math.floor(sec / 60);
  const h = Math.floor(m / 60);
  if (h > 0) return `${h}j ${m % 60}m`;
  return `${m} menit`;
}

// ── Auth ─────────────────────────────────────────────────────────────

$("#tab-login").onclick = () => {
  $("#tab-login").classList.add("active");
  $("#tab-register").classList.remove("active");
  show($("#form-login"));
  hide($("#form-register"));
};
$("#tab-register").onclick = () => {
  $("#tab-register").classList.add("active");
  $("#tab-login").classList.remove("active");
  show($("#form-register"));
  hide($("#form-login"));
};

$("#form-login").onsubmit = async (e) => {
  e.preventDefault();
  try {
    const data = await api("/api/auth/login", {
      method: "POST",
      body: JSON.stringify({
        email: $("#login-email").value,
        password: $("#login-password").value,
      }),
    });
    token = data.parent.token;
    localStorage.setItem("parentcare_token", token);
    enterDashboard(data.parent);
  } catch (err) {
    $("#auth-error").textContent = err.message;
    show($("#auth-error"));
  }
};

$("#form-register").onsubmit = async (e) => {
  e.preventDefault();
  try {
    const data = await api("/api/auth/register", {
      method: "POST",
      body: JSON.stringify({
        name: $("#reg-name").value,
        email: $("#reg-email").value,
        password: $("#reg-password").value,
      }),
    });
    token = data.parent.token;
    localStorage.setItem("parentcare_token", token);
    enterDashboard(data.parent);
  } catch (err) {
    $("#auth-error").textContent = err.message;
    show($("#auth-error"));
  }
};

$("#btn-logout").onclick = () => {
  token = "";
  localStorage.removeItem("parentcare_token");
  if (ws) ws.close();
  hide($("#dashboard-view"));
  show($("#auth-view"));
};

// ── Dashboard ────────────────────────────────────────────────────────

async function enterDashboard(parent) {
  hide($("#auth-view"));
  show($("#dashboard-view"));
  $("#parent-greeting").textContent = `Halo, ${parent.name}`;
  initMap();
  connectWs();
  await refreshDashboard();
  setInterval(refreshDashboard, 15000);
}

async function refreshDashboard() {
  const [data, childrenData] = await Promise.all([
    api("/api/parent/dashboard", { headers: authHeaders() }),
    api("/api/parent/children", { headers: authHeaders() }),
  ]);
  childrenCache = childrenData.children || [];
  renderChildSelects();
  renderDevices(data.devices || []);
  renderNotifications(data.notifications || []);
  renderAlerts(data.alerts || []);
  renderScreenTime(data.screen_time || []);
  renderGeofences(data.geofences || []);
  renderSchedules(data.schedules || []);
  renderMap(data.locations || [], data.geofences || []);
}

function renderDevices(devices) {
  const el = $("#devices-list");
  if (!devices.length) {
    el.innerHTML = '<p class="hint">Belum ada perangkat terhubung. Tambah anak & pasangkan HP.</p>';
    return;
  }
  el.innerHTML = devices.map((d) => {
    const online = Date.now() / 1000 - d.last_seen < 180;
    return `<div class="device-card">
      <div><strong>${d.device_label}</strong> — ${d.child_name || "Anak"}</div>
      <div class="meta">
        <span class="${online ? "online" : "offline"}">${online ? "● Online" : "● Offline"}</span>
        · Baterai ${d.battery_level || 0}%
        · Terakhir aktif ${fmtTime(d.last_seen)}
      </div>
    </div>`;
  }).join("");
}

function renderNotifications(items) {
  const el = $("#notifications-list");
  if (!items.length) {
    el.innerHTML = '<p class="hint">Belum ada notifikasi.</p>';
    return;
  }
  el.innerHTML = items.map((n) => {
    const risk = n.risk_level !== "normal" ? `risk-${n.risk_level}` : "";
    const riskTag = n.risk_category ? ` ⚠️ ${n.risk_category}` : "";
    return `<div class="feed-item ${risk}">
      <div class="meta">${n.child_name} · ${n.app_name} · ${fmtTime(n.created_at)}${riskTag}</div>
      <div class="title">${escapeHtml(n.title || "(tanpa judul)")}</div>
      <div>${escapeHtml(n.body || "")}</div>
      ${n.big_text ? `<div class="hint">${escapeHtml(n.big_text)}</div>` : ""}
    </div>`;
  }).join("");
}

function renderAlerts(items) {
  const el = $("#alerts-list");
  if (!items.length) {
    el.innerHTML = '<p class="hint">Belum ada peringatan.</p>';
    return;
  }
  el.innerHTML = items.map((a) => `<div class="feed-item risk-high">
    <div class="meta">${a.child_name} · ${a.alert_type} · ${fmtTime(a.created_at)}</div>
    <div class="title">${escapeHtml(a.message || a.alert_type)}</div>
  </div>`).join("");
}

function renderScreenTime(items) {
  const el = $("#screentime-list");
  if (!items.length) {
    el.innerHTML = '<p class="hint">Belum ada data screen time.</p>';
    return;
  }
  const max = Math.max(...items.map((i) => i.duration_seconds), 1);
  el.innerHTML = items.map((s) => `<div class="st-bar">
    <span style="width:120px">${escapeHtml(s.app_name || s.package_name)}</span>
    <div class="bar"><div class="fill" style="width:${(s.duration_seconds / max) * 100}%"></div></div>
    <span>${fmtDuration(s.duration_seconds)}</span>
  </div>`).join("");
}

function renderMap(locations, geofences = []) {
  if (!map) initMap();

  if (locations.length) {
    const latest = locations[0];
    map.setView([latest.latitude, latest.longitude], 15);
    if (marker) marker.setLatLng([latest.latitude, latest.longitude]);
    else marker = L.marker([latest.latitude, latest.longitude]).addTo(map);
    $("#map-meta").textContent =
      `${latest.child_name} · ${latest.device_label} · Akurasi ${Math.round(latest.accuracy || 0)}m · Baterai ${latest.battery_level || 0}% · ${fmtTime(latest.created_at)}`;
  } else {
    $("#map-meta").textContent = "Klik peta untuk set koordinat zona aman.";
  }

  map.eachLayer((layer) => {
    if (layer instanceof L.Circle) map.removeLayer(layer);
  });
  geofences.forEach((g) => {
    L.circle([g.latitude, g.longitude], {
      radius: g.radius_meters,
      color: "#5865f2",
      fillOpacity: 0.15,
    }).addTo(map).bindPopup(`<b>${escapeHtml(g.name)}</b><br>${escapeHtml(g.child_name)}`);
  });
}

function renderChildSelects() {
  const opts = childrenCache.map((c) => `<option value="${c.id}">${escapeHtml(c.name)}</option>`).join("");
  $("#gf-child").innerHTML = opts || '<option value="">Tambah anak dulu</option>';
  $("#sch-child").innerHTML = opts || '<option value="">Tambah anak dulu</option>';
}

function renderGeofences(items) {
  const el = $("#geofences-list");
  if (!items.length) {
    el.innerHTML = '<p class="hint">Belum ada zona aman.</p>';
    return;
  }
  el.innerHTML = items.map((g) => `<div class="zone-item">
    <div><strong>${escapeHtml(g.name)}</strong> — ${escapeHtml(g.child_name)}<br>
    <span class="hint">${g.latitude.toFixed(5)}, ${g.longitude.toFixed(5)} · radius ${g.radius_meters}m</span></div>
    <button data-del-gf="${g.id}">Hapus</button>
  </div>`).join("");
  el.querySelectorAll("[data-del-gf]").forEach((btn) => {
    btn.onclick = async () => {
      await api(`/api/parent/geofences/${btn.dataset.delGf}`, { method: "DELETE", headers: authHeaders() });
      refreshDashboard();
    };
  });
}

function renderSchedules(items) {
  const el = $("#schedules-list");
  if (!items.length) {
    el.innerHTML = '<p class="hint">Belum ada jadwal.</p>';
    return;
  }
  const modeLabel = { study: "📚 Belajar", sleep: "🌙 Tidur" };
  el.innerHTML = items.map((s) => `<div class="sch-item">
    <div><strong>${modeLabel[s.mode] || s.mode}</strong> — ${escapeHtml(s.child_name)}<br>
    <span class="hint">Hari ${s.days} · ${s.start_time}–${s.end_time}</span></div>
    <button data-del-sch="${s.id}">Hapus</button>
  </div>`).join("");
  el.querySelectorAll("[data-del-sch]").forEach((btn) => {
    btn.onclick = async () => {
      await api(`/api/parent/schedules/${btn.dataset.delSch}`, { method: "DELETE", headers: authHeaders() });
      refreshDashboard();
    };
  });
}

function initMap() {
  if (map) return;
  map = L.map("map").setView([-6.2, 106.8], 11);
  L.tileLayer("https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png", {
    attribution: "© OpenStreetMap",
  }).addTo(map);
  map.on("click", (e) => {
    $("#gf-lat").value = e.latlng.lat.toFixed(6);
    $("#gf-lng").value = e.latlng.lng.toFixed(6);
  });
}

function connectWs() {
  if (!token) return;
  const proto = location.protocol === "https:" ? "wss" : "ws";
  ws = new WebSocket(`${proto}://${location.host}/ws/parent?token=${token}`);
  ws.onmessage = () => refreshDashboard();
}

$("#btn-add-child").onclick = async () => {
  const name = prompt("Nama anak:");
  if (!name) return;
  const data = await api("/api/parent/children", {
    method: "POST",
    headers: authHeaders(),
    body: JSON.stringify({ name }),
  });
  $("#pair-child-name").textContent = data.child.name;
  $("#pair-code").textContent = data.pairing_code;
  show($("#pairing-panel"));
  refreshDashboard();
};

$("#form-geofence").onsubmit = async (e) => {
  e.preventDefault();
  await api("/api/parent/geofences", {
    method: "POST",
    headers: authHeaders(),
    body: JSON.stringify({
      child_id: parseInt($("#gf-child").value, 10),
      name: $("#gf-name").value,
      latitude: parseFloat($("#gf-lat").value),
      longitude: parseFloat($("#gf-lng").value),
      radius_meters: parseInt($("#gf-radius").value || "200", 10),
      zone_type: "custom",
    }),
  });
  e.target.reset();
  refreshDashboard();
};

$("#form-schedule").onsubmit = async (e) => {
  e.preventDefault();
  await api("/api/parent/schedules", {
    method: "POST",
    headers: authHeaders(),
    body: JSON.stringify({
      child_id: parseInt($("#sch-child").value, 10),
      mode: $("#sch-mode").value,
      days: $("#sch-days").value,
      start_time: $("#sch-start").value,
      end_time: $("#sch-end").value,
      whitelist_packages: [],
    }),
  });
  refreshDashboard();
};

function escapeHtml(s) {
  return String(s).replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;");
}

if (token) {
  api("/api/parent/dashboard", { headers: authHeaders() })
    .then(() => enterDashboard({ name: "Orang Tua" }))
    .catch(() => show($("#auth-view")));
} else {
  show($("#auth-view"));
}
