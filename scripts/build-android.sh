#!/usr/bin/env bash
# Builds the NetStar Remote Android app with the SDK's own tools, no Gradle: aapt2 for resources and the
# manifest, javac for the sources, d8 for the dex, zipalign and apksigner for the finished APK.
#
# The APK lands in android/netstar-remote.apk, where the release workflow picks it up.
#
# The SDK is looked for in ANDROID_HOME, ANDROID_SDK_ROOT, then the usual per-user location that
# Android Studio and sdkmanager install into.

set -euo pipefail
cd "$(dirname "$0")/.."

SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-${LOCALAPPDATA:-$HOME/AppData/Local}/Android/Sdk}}"
PLATFORM="$SDK/platforms/android-34/android.jar"
OUT="android/build"
APK="android/netstar-remote.apk"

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
node scripts/netstar-remote-icons.js > /dev/null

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
# Any jar beside the sources is on the class path, and its classes go into the dex too. The
# directory is empty now that the QR reader is gone, so both lists stay empty when no jar is there.
SEP=":"
if [ -n "$EXE" ]; then SEP=";"; fi
JARS=""
D8_JARS=""
for jar in android/libs/*.jar; do
  [ -e "$jar" ] || continue
  JARS="$JARS$SEP$jar"
  D8_JARS="$D8_JARS $jar"
done
# shellcheck disable=SC2046
javac -nowarn -Xlint:-options -source 11 -target 11 -classpath "$PLATFORM$JARS" -d "$OUT/classes" \
  $(find android/src "$OUT/gen" -name '*.java')

echo "dex"
# shellcheck disable=SC2086
java -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 --lib "$PLATFORM" --min-api 24 --output "$OUT/dex" \
  $(find "$OUT/classes" -name '*.class') $D8_JARS

echo "package"
cp "$OUT/base.apk" "$OUT/unsigned.apk"
# One dex or several: d8 splits when the classes outgrow the first one.
(cd "$OUT/dex" && jar uf ../unsigned.apk .)
"$BT/zipalign$EXE" -f -p 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"

# Release signing: the keystore stays outside the repository and CI gets it from GitHub Secrets.
# The build stops if any signing value is missing instead of falling back to a debug key.
: "${NETSTAR_REMOTE_KEYSTORE:?Set NETSTAR_REMOTE_KEYSTORE to the release keystore file.}"
: "${NETSTAR_REMOTE_KEYSTORE_PASSWORD:?Set NETSTAR_REMOTE_KEYSTORE_PASSWORD to the keystore password.}"
: "${NETSTAR_REMOTE_KEY_ALIAS:?Set NETSTAR_REMOTE_KEY_ALIAS to the key alias.}"
: "${NETSTAR_REMOTE_KEY_PASSWORD:?Set NETSTAR_REMOTE_KEY_PASSWORD to the key password.}"
if [ ! -f "$NETSTAR_REMOTE_KEYSTORE" ]; then
  echo "Release keystore not found: $NETSTAR_REMOTE_KEYSTORE" >&2
  exit 1
fi

java -jar "$BT/lib/apksigner.jar" sign \
  --ks "$NETSTAR_REMOTE_KEYSTORE" \
  --ks-pass "pass:$NETSTAR_REMOTE_KEYSTORE_PASSWORD" \
  --key-pass "pass:$NETSTAR_REMOTE_KEY_PASSWORD" \
  --ks-key-alias "$NETSTAR_REMOTE_KEY_ALIAS" \
  --out "$APK" "$OUT/aligned.apk"

java -jar "$BT/lib/apksigner.jar" verify "$APK" > /dev/null
echo "signed and verified"
ls -lh "$APK" | awk '{print $5, $9}'
