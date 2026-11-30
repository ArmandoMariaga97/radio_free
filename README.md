# Radio Free

App web personal para escuchar las emisoras de la Organización Radial Olímpica
(Olímpica Stereo, Radio Tiempo, La Reina, Emisora Atlántico) sin los anuncios
de las apps de terceros. Los streams son los mismos que usan las apps oficiales
(StreamTheWorld / Triton Digital).

## Funciones

- 26 emisoras en 17 ciudades, agrupadas por cadena.
- Favoritas (★) y búsqueda por ciudad o frecuencia.
- Recuerda la última emisora.
- Controles en la pantalla de bloqueo y en los auriculares (siguiente/anterior).
- Temporizador para apagar (🌙): 15, 30, 60 o 90 minutos.
- Reconexión automática si se cae la señal; prueba MP3 si falla AAC.
- La pausa corta la conexión, así que no gasta datos.

## Probar en el computador

```bash
python3 -m http.server 8765
```

Abrir http://localhost:8765

## Agregar o quitar emisoras

Editar `stations.js`. Cada emisora es una línea con su `mount` de
StreamTheWorld (por ejemplo `OLP_BOGOTAAAC`). Para saber si un mount existe:

```bash
curl -sIL https://playerservices.streamtheworld.com/api/livestream-redirect/OLP_BOGOTAAAC.aac | grep -i content-type
```

Debe responder `audio/aacp`.

## Usarla en el celular

Para instalarla como app hace falta servirla con HTTPS. Opciones gratis:
GitHub Pages, Netlify o Cloudflare Pages (basta subir esta carpeta tal cual,
no necesita compilar nada). Luego, en el celular:

- **Android (Chrome):** menú ⋮ → "Instalar app" / "Agregar a pantalla principal".
- **iPhone (Safari):** botón Compartir → "Agregar a inicio".
