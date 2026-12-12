#!/usr/bin/env bash
# Builds the NetConnect Android app with the SDK's own tools, no Gradle: aapt2 for resources and the
# manifest, javac for the sources, d8 for the dex, zipalign and apksigner for the finished APK.
#
# The APK lands in android/netconnect.apk, where the release workflow picks it up.
#
# The SDK is looked for in ANDROID_HOME, ANDROID_SDK_ROOT, then the usual per-user location that
# Android Studio and sdkmanager install into.

set -euo pipefail
cd "$(dirname "$0")/.."

SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-${LOCALAPPDATA:-$HOME/AppData/Local}/Android/Sdk}}"
PLATFORM="$SDK/platforms/android-34/android.jar"
OUT="android/build"
APK="android/netconnect.apk"

# The newest installed build-tools: the d8 in 34 cannot read what a current javac emits.
BT=""
for version in 37.0.0 36.1.0 36.0.0 35.0.1 35.0.0 34.0.0; do
  if [ -d "$SDK/build-tools/$version" ]; then
    BT="$SDK/build-tools/$version"
    break
  fi
done
if [ -z "$BT" ]; then
  echo "no build-tools installed under $SDK/build-tools" >&2
  exit 1
fi
echo "build-tools $(basename "$BT")"

# Windows' tools carry .exe; the Linux runners' do not.
EXE=""
if [ -e "$BT/aapt2.exe" ]; then EXE=".exe"; fi

for tool in "$BT/aapt2$EXE" "$BT/zipalign$EXE" "$BT/lib/d8.jar" "$BT/lib/apksigner.jar" "$PLATFORM"; do
  if [ ! -e "$tool" ]; then
    echo "missing $tool" >&2
    echo "install it with: sdkmanager \"build-tools;36.0.0\" \"platforms;android-34\"" >&2
    exit 1
  fi
done

rm -rf "$OUT"
mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/dex"

# Icon bitmaps for the app, from the same art as the page's own icons.
node scripts/netconnect-icons.js > /dev/null

echo "resources"
"$BT/aapt2$EXE" compile --dir android/res -o "$OUT/res.zip"
"$BT/aapt2$EXE" link \
  -o "$OUT/base.apk" \
  -I "$PLATFORM" \
  --manifest android/AndroidManifest.xml \
  --java "$OUT/gen" \
  --min-sdk-version 24 \
  --target-sdk-version 34 \
  "$OUT/res.zip"

echo "java"
# The QR reader is a jar beside the sources, so the class path carries android/libs. The
# separator belongs to the system, and the build runs on Windows and on Linux.
SEP=":"
if [ -n "$EXE" ]; then SEP=";"; fi
JARS=""
for jar in android/libs/*.jar; do
  [ -e "$jar" ] || continue
  JARS="$JARS$SEP$jar"
done
# shellcheck disable=SC2046
javac -nowarn -Xlint:-options -source 11 -target 11 -classpath "$PLATFORM$JARS" -d "$OUT/classes" \
  $(find android/src "$OUT/gen" -name '*.java')

echo "dex"
# The jars are inputs, not just a class path: their own classes have to be in the dex too.
# shellcheck disable=SC2046
java -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 --lib "$PLATFORM" --min-api 24 --output "$OUT/dex" \
  $(find "$OUT/classes" -name '*.class') android/libs/*.jar

echo "package"
cp "$OUT/base.apk" "$OUT/unsigned.apk"
# One dex or several: d8 splits when the classes outgrow the first one.
(cd "$OUT/dex" && jar uf ../unsigned.apk .)
"$BT/zipalign$EXE" -f -p 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"

# One key, kept beside the project so a rebuild installs over the previous app instead of beside it.
# It is the throwaway debug key, not a secret: see the README.
KEYSTORE="android/debug.keystore"
if [ ! -f "$KEYSTORE" ]; then
  keytool -genkeypair -noprompt \
    -keystore "$KEYSTORE" -storepass android -keypass android \
    -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=NetConnect, O=NetShell" > /dev/null 2>&1
  echo "made $KEYSTORE"
fi

java -jar "$BT/lib/apksigner.jar" sign \
  --ks "$KEYSTORE" --ks-pass pass:android --key-pass pass:android \
  --out "$APK" "$OUT/aligned.apk"

java -jar "$BT/lib/apksigner.jar" verify "$APK" > /dev/null
echo "signed and verified"
ls -lh "$APK" | awk '{print $5, $9}'
