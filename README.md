# Radio Free

App web personal para escuchar emisoras de radio colombianas en vivo, sin los
anuncios de las apps de terceros. Los streams son los mismos que usan las apps oficiales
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

## App de Android (celular, Android TV y Android Auto)

En `android-version/` está la app nativa. Es **un solo APK** para las tres cosas:

- **Celular:** muestra la misma app web, pero el audio lo reproduce Android
  directamente, así que sigue sonando con la pantalla apagada y tiene
  controles en la notificación y en la pantalla de bloqueo.
- **Android TV:** la abre en modo TV (`?tv=1`): cuadrícula grande, foco
  visible y manejo con las flechas del control.
- **Android Auto:** aparece "Radio Free" con tres secciones: **Favoritas**,
  **Ciudades** (todas las ciudades y sus emisoras) y **Emisoras** (por nombre).
  Funcionan los botones del timón y la voz ("Ok Google, pon Radio Tiempo Cali
  en Radio Free").

La lista de emisoras sale de `stations.json` publicado en GitHub Pages, así
que al agregar una emisora aparece en todos lados sin reinstalar el APK.

**Instalar en el celular:**

1. En Chrome abre `armandomariaga97.github.io/radio_free/radiofree.apk`.
2. Ábrelo y permite "instalar apps desconocidas" para Chrome (solo una vez).

**Activar en Android Auto** (Android Auto oculta las apps que no vienen de
la Play Store; se activa una sola vez):

1. Ajustes → Apps → Android Auto → "Ajustes adicionales en la app"
   (o busca "Android Auto" en los ajustes).
2. Toca **Versión** unas 10 veces hasta que avise que se activó el modo
   desarrollador.
3. Menú ⋮ → **Configuración para desarrolladores** → activa
   **Fuentes desconocidas**.
4. Conecta el carro: Radio Free aparece en las apps de audio.

**Instalar en la TV** (una sola vez se debe permitir "fuentes desconocidas"):

1. En la TV, instala **Downloader** (de AFTVnews) desde la Play Store.
2. Ábrela y escribe el código **`4837856`** (equivale a `aftv.news/4837856`;
   también sirve la URL completa `armandomariaga97.github.io/radio_free/radiofree.apk`).
3. Acepta instalar. Radio Free aparece en la fila de apps de la TV.

**Control remoto (TV):** flechas para moverse, OK para reproducir/pausar,
★ con flecha derecha, Canal +/− o ⏭/⏮ para cambiar de emisora, ⏯ para
pausar, Atrás para salir (apaga la radio).

**Cómo está hecha:** `MainActivity` (WebView con la app publicada),
`RadioService` (servicio de audio y menú de Android Auto), `AacStreamPlayer`
(reproductor AAC/AAC+ propio: arranca en ~2 s y guarda ~20 s de colchón para
los cortes de señal) y `Stations` (lee `stations.json`, con copia sin internet).

**Recompilar el APK** (solo si cambias el código Android):

```bash
android-version/build.sh
```

Requiere el SDK de Android en `/usr/local/share/android-commandlinetools` y
Java 17 en `android-version/.jdk17`.

**Llave de firma:** no se sube a git. Está respaldada en el llavero de macOS
(app Acceso a Llaveros) con los nombres "Radio Free TV - keystore (base64)" y
"Radio Free TV - keystore password". Si falta `android-version/radiofree.keystore`,
`build.sh` la restaura sola desde el llavero. Sin esa llave no se pueden
instalar actualizaciones encima de la app ya instalada en la TV.
