#!/bin/bash
# Build the Android app without Gradle, using the SDK's own tools.
#
#   ./build.sh          build build/elder-blaze-prototype.apk
#   ./build.sh test     also run the desktop test harness (writes build/frames/)
#
# Needs: the Android SDK (build-tools 34.0.0, platform android-34) and a JDK.
# Run setup.py first: it makes the pictures, sounds and text from your own copy of the game.
set -euo pipefail
cd "$(dirname "$0")"

if [ -z "${ANDROID_HOME:-}" ]; then
  [ -d "$HOME/Library/Android/sdk" ] && ANDROID_HOME="$HOME/Library/Android/sdk" || ANDROID_HOME="$HOME/Android/Sdk"
fi
SDK="$ANDROID_HOME"
BT="$SDK/build-tools/34.0.0"
ANDROID_JAR="$SDK/platforms/android-34/android.jar"
[ -z "${JAVA_HOME:-}" ] || export PATH="$JAVA_HOME/bin:$PATH"
unset JAVA_TOOL_OPTIONS

for f in "$BT/aapt2" "$BT/d8" "$BT/zipalign" "$BT/apksigner" "$ANDROID_JAR"; do
  [ -e "$f" ] || { echo "missing: $f" >&2; exit 1; }
done

command -v javac > /dev/null || { echo "no JDK found: set JAVA_HOME" >&2; exit 1; }
[ -f generated/local/elderblaze/core/Lang.java ] && [ -d assets/img ] || { echo "run setup.py first" >&2; exit 1; }
# Lang.java is compiled from generated/, where setup.py has filled in the original's words
sources() { find "$@" -name '*.java' ! -path 'core/src/*/Lang.java'; }

# start from clean compiler output so removed classes cannot linger
rm -rf build/classes build/dex build/desktop

if [ "${1:-}" = "test" ]; then
  mkdir -p build/desktop build/frames
  javac -nowarn -d build/desktop $(sources core/src generated desktop/src)
  # part 0 is the long run of checks in main; the groups that stand on their own are dealt out over the others
  PARTS=5
  for part in 0 $(seq 1 $PARTS); do
    [ "$part" = 0 ] && arg=0 || arg="$part/$PARTS"
    java -Xmx3g -cp build/desktop local.elderblaze.desktop.Harness assets build/frames "$arg" > "build/part-$part.log" 2>&1 &
    pids="${pids:-} $!"
  done
fi

mkdir -p build/classes build/dex
javac -nowarn --release 11 -cp "$ANDROID_JAR" -d build/classes $(sources core/src generated android/src)
"$BT/d8" --release --lib "$ANDROID_JAR" --min-api 24 --output build/dex $(find build/classes -name '*.class')

rm -rf build/res && mkdir -p build/res
"$BT/aapt2" compile --dir android/res -o build/res/res.zip
"$BT/aapt2" link -o build/unsigned.apk --manifest android/AndroidManifest.xml \
  -I "$ANDROID_JAR" -R build/res/res.zip -A assets -0 mid -0 wav -0 ogg -0 m4a --min-sdk-version 24 --target-sdk-version 34
(cd build/dex && zip -q -j ../unsigned.apk classes.dex)
"$BT/zipalign" -f 4 build/unsigned.apk build/aligned.apk

# A local test signing key, created once so later builds can update the app.
if [ ! -f debug.keystore ]; then
  keytool -genkeypair -keystore debug.keystore -storepass android -keypass android \
    -alias debug -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Local Debug"
fi
# the package is only signed once every part of the checks has passed
if [ "${1:-}" = "test" ]; then
  bad=0
  for pid in $pids; do wait "$pid" || bad=1; done
  cat build/part-*.log
  [ "$bad" = 0 ] || { echo "CHECKS FAILED: not signed" >&2; exit 1; }
  echo "ALL PASSED"
fi
"$BT/apksigner" sign --ks debug.keystore --ks-pass pass:android --key-pass pass:android \
  --out build/elder-blaze-prototype.apk build/aligned.apk
"$BT/apksigner" verify build/elder-blaze-prototype.apk
echo "built build/elder-blaze-prototype.apk"
