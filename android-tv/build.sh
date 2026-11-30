#!/bin/bash
# Compila y firma el APK de Radio Free para Android TV sin Gradle ni Android Studio.
# Uso:  ./build.sh        → genera ../tv.apk (se publica con GitHub Pages)
set -euo pipefail
cd "$(dirname "$0")"

SDK="${ANDROID_HOME:-/usr/local/share/android-commandlinetools}"
BT="$SDK/build-tools/34.0.0"
JAR="$SDK/platforms/android-34/android.jar"
OUT=build

# Las herramientas de Android (d8) no funcionan con Java 25: usar Java 17.
if [ -x .jdk17/bin/java ]; then export JAVA_HOME="$PWD/.jdk17"; export PATH="$JAVA_HOME/bin:$PATH"; fi
APK=../radiofree.apk   # publicado en .../radio_free/radiofree.apk (copia en tv.apk)

# Llave de firma (no se sube a git). La copia de respaldo vive en el llavero
# de macOS: "Radio Free TV - keystore (base64)" y "Radio Free TV - keystore password".
# Para instalar actualizaciones encima hay que firmar siempre con la misma llave.
KS=radiofree.keystore
PASSFILE=keystore.pass
KC_KS="Radio Free TV - keystore (base64)"
KC_PASS="Radio Free TV - keystore password"

if [ ! -f "$KS" ] && security find-generic-password -a radiofree -s "$KC_KS" >/dev/null 2>&1; then
  echo "→ Restaurando la llave de firma desde el llavero"
  security find-generic-password -a radiofree -s "$KC_KS" -w | base64 -D > "$KS"
fi
if [ ! -f "$PASSFILE" ] && security find-generic-password -a radiofree -s "$KC_PASS" >/dev/null 2>&1; then
  # Contraseña en un archivo temporal que se borra al terminar.
  PASSFILE=$(mktemp); trap 'rm -f "$PASSFILE"' EXIT
  security find-generic-password -a radiofree -s "$KC_PASS" -w > "$PASSFILE"
fi

if [ ! -f "$KS" ]; then
  echo "→ Creando llave de firma nueva ($KS) y guardándola en el llavero"
  head -c 18 /dev/urandom | base64 | tr -d '/+=' > "$PASSFILE"
  keytool -genkeypair -keystore "$KS" -alias radiofree -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass "$(cat $PASSFILE)" -keypass "$(cat $PASSFILE)" -dname "CN=Radio Free" >/dev/null 2>&1
  security add-generic-password -U -a radiofree -s "$KC_PASS" -w "$(cat $PASSFILE)"
  security add-generic-password -U -a radiofree -s "$KC_KS" -w "$(base64 -i $KS)"
fi

rm -rf "$OUT" && mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/res"

echo "→ Recursos"
mkdir -p assets && cp ../stations.json assets/stations.json   # copia sin internet
"$BT/aapt2" compile --dir res -o "$OUT/res/res.zip"
"$BT/aapt2" link -I "$JAR" --manifest AndroidManifest.xml --java "$OUT/gen" \
  -A assets -o "$OUT/unsigned.apk" "$OUT/res/res.zip"

echo "→ Java"
javac --release 11 -nowarn -Xlint:-options -cp "$JAR" -d "$OUT/classes" \
  $(find src "$OUT/gen" -name "*.java")

echo "→ DEX"
"$BT/d8" --release --min-api 21 --lib "$JAR" --output "$OUT" $(find "$OUT/classes" -name "*.class")
(cd "$OUT" && zip -q unsigned.apk classes.dex)

echo "→ Firma"
"$BT/zipalign" -f -p 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"
"$BT/apksigner" sign --ks "$KS" --ks-key-alias radiofree --ks-pass "file:$PASSFILE" \
  --v4-signing-enabled false --out "$APK" "$OUT/aligned.apk"
"$BT/apksigner" verify "$APK"

cp "$APK" ../tv.apk   # el enlace anterior de la TV sigue funcionando
echo "✓ Listo: $(pwd)/$APK ($(du -h "$APK" | cut -f1))"
