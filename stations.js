// Emisoras de la Organización Radial Olímpica (Colombia).
// `mount` es el nombre del stream en StreamTheWorld (Triton Digital), el
// mismo proveedor que usan las apps oficiales. Para agregar una emisora,
// añade una línea con su marca, ciudad, frecuencia (opcional) y mount.
// Comprobados el 2026-11-30.

export const BRANDS = {
  olimpica: { name: "Olímpica Stereo", color: "#e4002b" },
  tiempo:   { name: "Radio Tiempo",    color: "#0072ce" },
  reina:    { name: "La Reina",        color: "#b0007a" },
  atlantico:{ name: "Emisora Atlántico", color: "#00965e" },
};

export const STATIONS = [
  // Olímpica Stereo
  { brand: "olimpica", city: "Bogotá",        freq: "104.9", mount: "OLP_BOGOTAAAC" },
  { brand: "olimpica", city: "Medellín",      freq: "104.9", mount: "OLP_MEDELLINAAC" },
  { brand: "olimpica", city: "Cali",          freq: "104.5", mount: "OLP_CALIAAC" },
  { brand: "olimpica", city: "Barranquilla",  freq: "92.1",  mount: "OLP_BARRANQUILLAAAC" },
  { brand: "olimpica", city: "Cartagena",     freq: "90.5",  mount: "OLP_CARTAGENAAAC" },
  { brand: "olimpica", city: "Bucaramanga",   freq: "97.7",  mount: "OLP_BUCARAMANGAAAC" },
  { brand: "olimpica", city: "Santa Marta",   freq: "",      mount: "OLP_SANTA_MARTAAAC" },
  { brand: "olimpica", city: "Cúcuta",        freq: "",      mount: "OLP_CUCUTAAAC" },
  { brand: "olimpica", city: "Pereira",       freq: "",      mount: "OLP_PEREIRAAAC" },
  { brand: "olimpica", city: "Manizales",     freq: "",      mount: "OLP_MANIZALESAAC" },
  { brand: "olimpica", city: "Armenia",       freq: "",      mount: "OLP_ARMENIAAAC" },
  { brand: "olimpica", city: "Ibagué",        freq: "",      mount: "OLP_IBAGUEAAC" },
  { brand: "olimpica", city: "Neiva",         freq: "",      mount: "OLP_NEIVAAAC" },
  { brand: "olimpica", city: "Villavicencio", freq: "",      mount: "OLP_VILLAVICENCIOAAC" },
  { brand: "olimpica", city: "Valledupar",    freq: "93.7",  mount: "OLP_VALLEDUPARAAC" },
  { brand: "olimpica", city: "Montería",      freq: "",      mount: "OLP_MONTERIAAAC" },
  { brand: "olimpica", city: "Sincelejo",     freq: "101.5", mount: "OLP_SINCELEJOAAC" },

  // Radio Tiempo
  { brand: "tiempo", city: "Medellín",     freq: "",      mount: "RT_MEDELLINAAC" },
  { brand: "tiempo", city: "Cali",         freq: "89.5",  mount: "RT_CALIAAC" },
  { brand: "tiempo", city: "Barranquilla", freq: "",      mount: "RT_BARRANQUILLAAAC" },
  { brand: "tiempo", city: "Cartagena",    freq: "",      mount: "RT_CARTAGENAAAC" },
  { brand: "tiempo", city: "Montería",     freq: "104.5", mount: "RT_MONTERIAAAC" },
  { brand: "tiempo", city: "Sincelejo",    freq: "97.3",  mount: "RT_SINCELEJOAAC" },

  // La Reina
  { brand: "reina", city: "Barranquilla", freq: "",     mount: "RNA_BARRANQUILLAAAC" },
  { brand: "reina", city: "Cartagena",    freq: "95.5", mount: "RNA_CARTAGENAAAC" },

  // Emisora Atlántico
  { brand: "atlantico", city: "Barranquilla", freq: "", mount: "ATL_BARRANQUILLAAAC" },
];

const BASE = "https://playerservices.streamtheworld.com/api/livestream-redirect/";

// URLs a probar en orden: AAC (mejor calidad por kbps) y, si falla, MP3.
export function streamUrls(station) {
  const mp3 = station.mount.replace(/AAC$/, "");
  return [`${BASE}${station.mount}.aac`, `${BASE}${mp3}.mp3`];
}

export function stationId(station) {
  return station.mount;
}
