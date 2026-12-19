#!/usr/bin/env bash
# Builds thehro.apk without Gradle or the Android SDK manager.
# Needs (Ubuntu): apt install aapt zipalign apksigner dalvik-exchange android-sdk-platform-23 openjdk-21-jdk
# and an API 35+ framework jar for compiling (Robolectric's android-all from Maven Central works):
#   curl -o android-all.jar https://repo1.maven.org/maven2/org/robolectric/android-all/16-robolectric-13921718/android-all-16-robolectric-13921718.jar
set -euo pipefail
cd "$(dirname "$0")/.."
ANDROID_ALL=${ANDROID_ALL:-/tmp/aj/all36.jar}          # compile against API 36 (Android 16)
RES_JAR=${RES_JAR:-/usr/lib/android-sdk/platforms/android-23/android.jar}  # resource table for aapt
KEYSTORE=${KEYSTORE:-tools/demo-key.jks}
OUT=build
mkdir -p "$OUT"
find "$OUT" -mindepth 1 -delete
mkdir -p "$OUT/gen" "$OUT/classes"
if [ ! -f "$KEYSTORE" ]; then
  keytool -genkeypair -keystore "$KEYSTORE" -storepass thehro-demo -keypass thehro-demo -alias thehro \
    -dname "CN=Thehro demo" -keyalg RSA -keysize 2048 -validity 10000 -noprompt
fi
# The app's screens are the web app at the repo root, copied into assets/web.
mkdir -p "$OUT/assets/web"
cp -r assets/. "$OUT/assets/"
(cd .. && cp -r index.html manifest.webmanifest css js fonts icons vendor "android/$OUT/assets/web/")
aapt package -f -m -J "$OUT/gen" -M AndroidManifest.xml -S res -A "$OUT/assets" -I "$RES_JAR" -F "$OUT/unsigned.apk"
javac -nowarn -Xlint:-options -encoding UTF-8 -source 8 -target 8 -cp "$ANDROID_ALL" -d "$OUT/classes" \
  $(find "$OUT/gen" src -name '*.java')
dalvik-exchange --dex --min-sdk-version=26 --output="$OUT/classes.dex" "$OUT/classes"
if grep -q "LambdaMetafactory" "$OUT/classes.dex"; then
  echo "ERROR: classes.dex contains invokedynamic/LambdaMetafactory which crashes on Android ART" >&2
  exit 1
fi
(cd "$OUT" && zip -qj unsigned.apk classes.dex)
zipalign -f 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"
apksigner sign --ks "$KEYSTORE" --ks-pass pass:thehro-demo --key-pass pass:thehro-demo --min-sdk-version 29 \
  --out "$OUT/thehro.apk" "$OUT/aligned.apk"
apksigner verify "$OUT/thehro.apk"
echo "Built $OUT/thehro.apk ($(du -h "$OUT/thehro.apk" | cut -f1))"
