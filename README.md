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

## Android TV

En la carpeta `android-tv/` está una app mínima (WebView) que abre la versión
publicada en modo TV (`?tv=1`): cuadrícula grande, foco visible y manejo con
las flechas del control. Las emisoras se actualizan desde GitHub sin
reinstalar el APK.

**Instalar en la TV** (una sola vez se debe permitir "fuentes desconocidas"):

1. En la TV, instala **Downloader** (de AFTVnews) desde la Play Store.
2. Ábrela y escribe: `armandomariaga97.github.io/radio_free/tv.apk`
3. Acepta instalar. Radio Free aparece en la fila de apps de la TV.

Alternativa: la app **Send Files to TV** (en el celular y en la TV) para
enviar `tv.apk` directamente.

**Control remoto:** flechas para moverse, OK para reproducir/pausar, ★ con
flecha derecha, botones Canal +/− o ⏭/⏮ para cambiar de emisora, ⏯ para
pausar.

**Recompilar el APK** (solo si cambias el código Android):

```bash
android-tv/build.sh
```

Requiere el SDK de Android en `/usr/local/share/android-commandlinetools` y
Java 17 en `android-tv/.jdk17`.

**Llave de firma:** no se sube a git. Está respaldada en el llavero de macOS
(app Acceso a Llaveros) con los nombres "Radio Free TV - keystore (base64)" y
"Radio Free TV - keystore password". Si falta `android-tv/radiofree.keystore`,
`build.sh` la restaura sola desde el llavero. Sin esa llave no se pueden
instalar actualizaciones encima de la app ya instalada en la TV.
