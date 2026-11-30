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
    b.onclick = () => { filter = key; store.set("filter", key); renderFilters(); renderList(); };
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

  row.querySelector(".fav").onclick = (e) => {
    e.stopPropagation();
    favs.has(id) ? favs.delete(id) : favs.add(id);
    store.set("favs", [...favs]);
    renderList();
  };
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
  if (!("mediaSession" in navigator) || !current) return;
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

if ("mediaSession" in navigator) {
  const ms = navigator.mediaSession;
  const set = (action, fn) => { try { ms.setActionHandler(action, fn); } catch {} };
  set("play", () => { if (current) { retries = 0; play(current); } });
  set("pause", () => stop());
  set("stop", () => stop());
  set("previoustrack", () => play(neighbor(-1)));
  set("nexttrack", () => play(neighbor(1)));
}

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

// ---------- Inicio ----------
renderFilters();
renderList();
if (current) { showPlayer(); setState("paused", "Toca ▶ para escuchar"); updateMediaSession(); }

if ("serviceWorker" in navigator && location.protocol !== "file:") {
  navigator.serviceWorker.register("sw.js").catch(() => {});
}
