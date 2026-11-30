import { BRANDS, STATIONS, streamUrls, stationId } from "./stations.js";

// ---------- Almacenamiento local (puede fallar en modo privado) ----------
const store = {
  get(key, fallback) {
    try {
      const v = localStorage.getItem("rf:" + key);
      return v === null ? fallback : JSON.parse(v);
    } catch { return fallback; }
  },
  set(key, value) {
    try { localStorage.setItem("rf:" + key, JSON.stringify(value)); } catch {}
  },
};

// ---------- Estado ----------
const favs = new Set(store.get("favs", []));
let filter = store.get("filter", favs.size ? "fav" : "all");
let query = "";
let current = STATIONS.find((s) => stationId(s) === store.get("last", null)) || null;
let wantPlaying = false;   // el usuario quiere oír la radio
let urlIndex = 0;          // cuál URL del stream se está probando (AAC, MP3)
let retries = 0;           // reintentos tras cortes de red
let retryTimer = null;
let sleepAt = null;        // timestamp en que se apaga
let sleepTimer = null;

const audio = new Audio();
audio.preload = "none";

// Dentro de la app de Android, el audio lo reproduce el servicio nativo
// (el mismo que usa Android Auto), así sigue sonando con la pantalla apagada.
const NATIVE = window.RadioFreeNative || null;

// ---------- Elementos ----------
const $ = (id) => document.getElementById(id);
const listEl = $("list");
const filtersEl = $("filters");
const playerEl = $("player");
const searchEl = $("search");

// ---------- Utilidades ----------
const norm = (s) => s.normalize("NFD").replace(/[̀-ͯ]/g, "").toLowerCase();
const initials = (name) => name.split(/\s+/).map((w) => w[0]).join("").slice(0, 2).toUpperCase();
const label = (s) => `${BRANDS[s.brand].name} ${s.city}`;

function badgeHtml(s) {
  return s.freq ? s.freq : initials(BRANDS[s.brand].name);
}

// ---------- Filtros ----------
function renderFilters() {
  const opts = [
    ["fav", "★ Favoritas"],
    ["all", "Todas"],
    ...Object.entries(BRANDS).map(([k, b]) => [k, b.name]),
  ];
  filtersEl.innerHTML = "";
  for (const [key, text] of opts) {
    const b = document.createElement("button");
    b.className = "chip";
    b.textContent = text;
    b.setAttribute("aria-pressed", String(filter === key));
    b.dataset.fk = "chip:" + key;
    b.onclick = () => keepFocus(() => { filter = key; store.set("filter", key); renderFilters(); renderList(); });
    filtersEl.appendChild(b);
  }
}

// ---------- Lista ----------
function visibleStations() {
  const q = norm(query.trim());
  return STATIONS.filter((s) => {
    if (filter === "fav" && !favs.has(stationId(s))) return false;
    if (filter !== "fav" && filter !== "all" && s.brand !== filter) return false;
    if (q && !norm(`${label(s)} ${s.freq}`).includes(q)) return false;
    return true;
  });
}

function renderList() {
  const items = visibleStations();
  listEl.innerHTML = "";

  if (!items.length) {
    listEl.innerHTML = filter === "fav" && !query
      ? `<p class="empty">Aún no tienes favoritas.<br>Toca la ★ de una emisora para agregarla.</p>`
      : `<p class="empty">No hay emisoras que coincidan.</p>`;
    return;
  }

  let lastBrand = null;
  for (const s of items) {
    if (s.brand !== lastBrand && filter !== "fav") {
      const h = document.createElement("h2");
      h.className = "section-title";
      h.textContent = BRANDS[s.brand].name;
      listEl.appendChild(h);
      lastBrand = s.brand;
    }
    listEl.appendChild(stationRow(s));
  }
}

function stationRow(s) {
  const id = stationId(s);
  const row = document.createElement("div");
  row.className = "station";
  row.style.setProperty("--brand", BRANDS[s.brand].color);
  row.dataset.id = id;
  row.dataset.fk = "row:" + id;
  row.setAttribute("role", "button");
  row.tabIndex = 0;
  if (current && stationId(current) === id) {
    row.classList.add("active");
    if (wantPlaying && !audio.paused) row.classList.add("playing");
  }
  row.innerHTML = `
    <div class="badge">${badgeHtml(s)}</div>
    <div class="st-text">
      <div class="st-city">${s.city}</div>
      <div class="st-brand">${BRANDS[s.brand].name}${s.freq ? " · " + s.freq + " FM" : ""}</div>
    </div>
    <div class="eq" aria-hidden="true"><i></i><i></i><i></i></div>
    <button class="fav" aria-label="Favorita" aria-pressed="${favs.has(id)}">
      <svg viewBox="0 0 24 24"><path d="M12 3.5l2.6 5.3 5.9.9-4.3 4.1 1 5.8L12 16.9l-5.2 2.7 1-5.8-4.3-4.1 5.9-.9z" stroke-linejoin="round"/></svg>
    </button>`;

  const favBtn = row.querySelector(".fav");
  favBtn.dataset.fk = "fav:" + id;
  favBtn.onclick = (e) => {
    e.stopPropagation();
    keepFocus(() => {
      favs.has(id) ? favs.delete(id) : favs.add(id);
      store.set("favs", [...favs]);
      syncFavs();
      renderList();
    });
  };
  favBtn.onkeydown = (e) => e.stopPropagation(); // que Enter no active también la fila
  const select = () => {
    if (current && stationId(current) === id && wantPlaying) togglePlay();
    else play(s);
  };
  row.onclick = select;
  row.onkeydown = (e) => { if (e.key === "Enter" || e.key === " ") { e.preventDefault(); select(); } };
  return row;
}

// ---------- Reproductor ----------
function setState(state, msg) {
  playerEl.dataset.state = state;
  const status = $("p-status");
  status.classList.toggle("error", state === "error");
  status.textContent = msg ?? {
    playing: "En vivo",
    loading: "Conectando…",
    paused: "En pausa",
    error: "No se pudo conectar · toca ▶ para reintentar",
  }[state];
  $("btn-play").setAttribute("aria-label", state === "playing" || state === "loading" ? "Pausar" : "Reproducir");
  if ("mediaSession" in navigator) {
    navigator.mediaSession.playbackState = state === "playing" || state === "loading" ? "playing" : "paused";
  }
  // Refresca el ecualizador en la lista
  document.querySelectorAll(".station").forEach((el) => {
    const isCur = current && el.dataset.id === stationId(current);
    el.classList.toggle("active", !!isCur);
    el.classList.toggle("playing", !!isCur && state === "playing");
  });
}

function showPlayer() {
  if (!current) return;
  playerEl.hidden = false;
  const badge = $("p-badge");
  badge.style.setProperty("--brand", BRANDS[current.brand].color);
  badge.textContent = badgeHtml(current);
  $("p-title").textContent = label(current);
}

function play(station) {
  clearTimeout(retryTimer);
  if (station !== current) retries = 0;
  current = station;
  store.set("last", stationId(station));
  wantPlaying = true;
  urlIndex = 0;
  showPlayer();
  if (NATIVE) { setState("loading"); NATIVE.play(stationId(station)); return; }
  updateMediaSession();
  startStream();
}

function startStream() {
  const urls = streamUrls(current);
  setState("loading");
  audio.src = urls[urlIndex];
  audio.play().catch((err) => {
    // NotAllowedError: el navegador bloqueó el autoplay; espera un toque.
    if (err.name === "NotAllowedError") { wantPlaying = false; setState("paused"); }
  });
}

// Para la radio en vivo, "pausa" = cortar la conexión (no gasta datos).
// Al reanudar se vuelve a conectar y se escucha lo que suena ahora.
function stop(msgState = "paused") {
  wantPlaying = false;
  clearTimeout(retryTimer);
  if (NATIVE) { NATIVE.stop(); setState(msgState); return; }
  audio.pause();
  audio.removeAttribute("src");
  audio.load();
  setState(msgState);
}

function togglePlay() {
  if (!current) return;
  if (wantPlaying) stop();
  else { retries = 0; play(current); }
}

audio.addEventListener("playing", () => { retries = 0; setState("playing"); });
audio.addEventListener("waiting", () => { if (wantPlaying) setState("loading", "Cargando…"); });

function recover() {
  if (!wantPlaying) return;
  const urls = streamUrls(current);
  // Primero prueba el formato alternativo (MP3) y luego reintenta con espera.
  if (urlIndex < urls.length - 1) { urlIndex++; startStream(); return; }
  if (retries < 5) {
    retries++;
    urlIndex = 0;
    const wait = Math.min(2000 * retries, 10000);
    setState("loading", `Reconectando… (${retries})`);
    retryTimer = setTimeout(startStream, wait);
    return;
  }
  stop("error");
}

audio.addEventListener("error", () => { if (audio.getAttribute("src")) recover(); });
audio.addEventListener("ended", recover);

// Si se recupera la red, vuelve a conectar
window.addEventListener("online", () => {
  if (wantPlaying && audio.paused) { retries = 0; urlIndex = 0; startStream(); }
});

$("btn-play").onclick = togglePlay;

// ---------- Controles de pantalla de bloqueo / auriculares ----------
function updateMediaSession() {
  if (NATIVE || !("mediaSession" in navigator) || !current) return;
  navigator.mediaSession.metadata = new MediaMetadata({
    title: label(current),
    artist: current.freq ? `${current.freq} FM · En vivo` : "En vivo",
    album: "Radio Free",
    artwork: [
      { src: "icons/icon-192.png", sizes: "192x192", type: "image/png" },
      { src: "icons/icon-512.png", sizes: "512x512", type: "image/png" },
    ],
  });
}

function neighbor(step) {
  const pool = visibleStations().length ? visibleStations() : STATIONS;
  const i = pool.findIndex((s) => current && stationId(s) === stationId(current));
  return pool[(i + step + pool.length) % pool.length];
}

if ("mediaSession" in navigator && !NATIVE) {
  const ms = navigator.mediaSession;
  const set = (action, fn) => { try { ms.setActionHandler(action, fn); } catch {} };
  set("play", () => { if (current) { retries = 0; play(current); } });
  set("pause", () => stop());
  set("stop", () => stop());
  set("previoustrack", () => play(neighbor(-1)));
  set("nexttrack", () => play(neighbor(1)));
}

// ---------- Puente con la app nativa (Android) ----------
// Las favoritas se copian a la app para mostrarlas en Android Auto.
function syncFavs() {
  try { NATIVE?.setFavorites(JSON.stringify([...favs])); } catch {}
}

// La app avisa cada cambio de estado (también si se controla desde el carro,
// la notificación o los audífonos).
window.rfNativeState = (st) => {
  if (!st) return;
  const station = STATIONS.find((s) => stationId(s) === st.mount);
  if (station) { current = station; store.set("last", st.mount); showPlayer(); }
  const state = st.state === "stopped" ? "paused" : st.state;
  wantPlaying = state === "playing" || state === "loading";
  if (current) setState(state);
};

// ---------- Temporizador para apagar ----------
const SLEEP_STEPS = [0, 15, 30, 60, 90]; // minutos
function renderSleep() {
  const btn = $("btn-sleep");
  const lbl = $("sleep-label");
  if (!sleepAt) { btn.classList.remove("on"); lbl.textContent = ""; btn.title = "Apagar en…"; return; }
  const mins = Math.max(1, Math.ceil((sleepAt - Date.now()) / 60000));
  btn.classList.add("on");
  lbl.textContent = mins + "'";
  btn.title = `Se apaga en ${mins} min`;
}

$("btn-sleep").onclick = () => {
  const curMins = sleepAt ? Math.ceil((sleepAt - Date.now()) / 60000) : 0;
  const next = SLEEP_STEPS.find((m) => m > curMins) ?? 0;
  clearInterval(sleepTimer);
  sleepAt = next ? Date.now() + next * 60000 : null;
  if (sleepAt) {
    sleepTimer = setInterval(() => {
      if (Date.now() >= sleepAt) { clearInterval(sleepTimer); sleepAt = null; stop(); }
      renderSleep();
    }, 15000);
  }
  renderSleep();
};

// ---------- Búsqueda ----------
searchEl.addEventListener("input", () => {
  query = searchEl.value;
  // Al buscar, mira en todas las emisoras aunque esté en "Favoritas"
  if (query && filter === "fav") { filter = "all"; renderFilters(); }
  renderList();
});

// ---------- Modo TV (control remoto) ----------
// La app de Android TV abre la página con ?tv=1.
const TV = /[?&]tv=1\b/.test(location.search) || /RadioFreeTV/.test(navigator.userAgent);

// Enfoca un elemento y lo marca (el :focus no siempre se pinta en WebView).
function focusEl(el) {
  if (!el) return;
  document.querySelector(".tv-focus")?.classList.remove("tv-focus");
  el.classList.add("tv-focus");
  el.focus({ preventScroll: true });
}

// Re-dibuja sin perder el elemento enfocado (importante con el control remoto).
function keepFocus(fn) {
  const fk = document.activeElement?.dataset?.fk;
  fn();
  if (fk) {
    const el = document.querySelector(`[data-fk="${CSS.escape(fk)}"]`) || listEl.querySelector(".station");
    focusEl(el);
  }
}

// Navegación con las flechas: elige el elemento más cercano en esa dirección.
function focusables() {
  return [...document.querySelectorAll(".chip, .station, .fav, #btn-sleep, #btn-play")]
    .filter((el) => el.offsetParent !== null || el.closest(".player:not([hidden])"));
}

function moveFocus(dir) {
  const from = document.activeElement;
  const items = focusables();
  if (!items.includes(from)) { focusEl(listEl.querySelector(".station.active") || items[0]); return; }
  if (!from.closest(".player")) lastListFocus = from;
  // La ★ está dentro de la fila: derecha entra a ella, izquierda vuelve a la fila.
  if (dir === "ArrowRight" && from.classList.contains("station")) { focusEl(from.querySelector(".fav")); return; }
  if (dir === "ArrowLeft" && from.classList.contains("fav")) { focusEl(from.closest(".station")); return; }
  // Desde el reproductor, "arriba" vuelve a donde estabas en la lista.
  if (dir === "ArrowUp" && from.closest(".player") && lastListFocus?.isConnected) {
    focusEl(lastListFocus);
    lastListFocus.scrollIntoView({ block: "center", behavior: "smooth" });
    return;
  }
  const a = from.getBoundingClientRect();
  const vertical = dir === "ArrowUp" || dir === "ArrowDown";
  const inPlayer = !!from.closest(".player");
  // El reproductor se mueve solo con izquierda/derecha; la lista, entre sí.
  // Arriba/abajo nunca caen en la ★ (se llega a ella con derecha desde la fila).
  const pool = items.filter((el) =>
    !!el.closest(".player") === inPlayer &&
    !(vertical && el.classList.contains("fav") && !from.classList.contains("fav")));
  let best = null, bestScore = Infinity;
  for (const el of pool) {
    if (el === from) continue;
    const b = el.getBoundingClientRect();
    // distancia entre bordes en la dirección pedida (debe ser >= 0)
    const gap = { ArrowUp: a.top - b.bottom, ArrowDown: b.top - a.bottom,
                  ArrowLeft: a.left - b.right, ArrowRight: b.left - a.right }[dir];
    if (gap < -4) continue;
    // ¿se solapan en el eje perpendicular? (misma fila / misma columna)
    const overlap = vertical
      ? Math.min(a.right, b.right) - Math.max(a.left, b.left)
      : Math.min(a.bottom, b.bottom) - Math.max(a.top, b.top);
    const cross = vertical
      ? Math.abs((b.left + b.right) / 2 - (a.left + a.right) / 2)
      : Math.abs((b.top + b.bottom) / 2 - (a.top + a.bottom) / 2);
    // Preferir los que están alineados; luego los más cercanos.
    const score = (overlap > 0 ? 0 : 100000) + Math.max(gap, 0) * 4 + cross;
    if (score < bestScore) { bestScore = score; best = el; }
  }
  // Al final de la lista, "abajo" baja al reproductor.
  if (!best && dir === "ArrowDown" && !inPlayer && !playerEl.hidden) best = $("btn-play");
  if (best) {
    focusEl(best);
    if (!best.closest(".player")) best.scrollIntoView({ block: "center", inline: "nearest", behavior: "smooth" });
  }
}

// Llamado desde la app de Android TV con el botón play/pausa del control.
window.rfToggle = () => {
  if (current) togglePlay();
  else { const first = visibleStations()[0] || STATIONS[0]; play(first); }
};

let lastListFocus = null;

if (TV) {
  document.documentElement.classList.add("tv");
  document.addEventListener("keydown", (e) => {
    if (e.key.startsWith("Arrow")) { e.preventDefault(); moveFocus(e.key); }
    else if (e.key === "MediaPlayPause" || e.key === "MediaPlay" || e.key === "MediaPause") { e.preventDefault(); window.rfToggle(); }
    else if (e.key === "MediaTrackNext" || e.key === "ChannelUp") { e.preventDefault(); play(neighbor(1)); }
    else if (e.key === "MediaTrackPrevious" || e.key === "ChannelDown") { e.preventDefault(); play(neighbor(-1)); }
  });
}

// ---------- Inicio ----------
renderFilters();
renderList();
if (current) { showPlayer(); setState("paused", TV ? "Pulsa OK para escuchar" : "Toca ▶ para escuchar"); updateMediaSession(); }
if (NATIVE) {
  syncFavs();
  try { window.rfNativeState(JSON.parse(NATIVE.getState())); } catch {}
}
if (TV) focusEl(listEl.querySelector(".station.active") || listEl.querySelector(".station") || filtersEl.querySelector(".chip"));

if ("serviceWorker" in navigator && location.protocol !== "file:") {
  navigator.serviceWorker.register("sw.js").catch(() => {});
}
