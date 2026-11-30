// Las emisoras viven en stations.json (la misma lista la usa la app de
// Android para el celular, la TV y Android Auto). Para agregar una emisora,
// añade una línea allí con su marca, ciudad, frecuencia (opcional) y mount.

const data = await fetch(new URL("stations.json", import.meta.url), { cache: "no-cache" })
  .then((r) => r.json());

export const BRANDS = data.brands;
export const STATIONS = data.stations;
const BASE = data.streamBase;

// URLs a probar en orden: AAC (mejor calidad por kbps) y, si falla, MP3.
export function streamUrls(station) {
  const mp3 = station.mount.replace(/AAC$/, "");
  return [`${BASE}${station.mount}.aac`, `${BASE}${mp3}.mp3`];
}

export function stationId(station) {
  return station.mount;
}
