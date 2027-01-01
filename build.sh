#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
SDK="${ANDROID_SDK_ROOT:-/home/box/android-sdk}"
BT="$SDK/build-tools/35.0.0"
PLATFORM="$SDK/platforms/android-35/android.jar"
KEYSTORE="${KEYSTORE:-/home/box/.android/debug.keystore}"
KEY_ALIAS="${KEY_ALIAS:-androiddebugkey}"
KEY_PASS="${KEY_PASS:-android}"

WORK="$ROOT/build_tmp"
rm -rf "$WORK"
mkdir -p "$WORK/gen" "$WORK/obj" "$WORK/dex" "$WORK/res_flat"

"$BT/aapt2" compile --dir "$ROOT/app/src/main/res" -o "$WORK/res_flat/"

"$BT/aapt2" link \
  -o "$WORK/base.apk" \
  -I "$PLATFORM" \
  --manifest "$ROOT/app/src/main/AndroidManifest.xml" \
  --java "$WORK/gen" \
  --min-sdk-version 26 \
  --target-sdk-version 35 \
  "$WORK/res_flat/"*.flat

find "$ROOT/app/src/main/java" "$WORK/gen" -name "*.java" > "$WORK/sources.list"
javac -source 11 -target 11 \
  -classpath "$PLATFORM" \
  -d "$WORK/obj" \
  @"$WORK/sources.list"

mapfile -t CLASSES < <(find "$WORK/obj" -name "*.class")
"$BT/d8" --release --min-api 26 --lib "$PLATFORM" --output "$WORK/dex" "${CLASSES[@]}"

cp "$WORK/base.apk" "$WORK/unaligned.apk"
python3 -c '
import glob, os, sys, zipfile
z = zipfile.ZipFile(sys.argv[1], "a", compression=zipfile.ZIP_DEFLATED, compresslevel=9)
for p in sorted(glob.glob(os.path.join(sys.argv[2], "*.dex"))):
    z.write(p, os.path.basename(p))
z.close()
' "$WORK/unaligned.apk" "$WORK/dex"

"$BT/zipalign" -f -p 4 "$WORK/unaligned.apk" "$WORK/aligned.apk"
"$BT/apksigner" sign \
  --ks "$KEYSTORE" \
  --ks-key-alias "$KEY_ALIAS" \
  --ks-pass "pass:$KEY_PASS" \
  --key-pass "pass:$KEY_PASS" \
  --v1-signing-enabled false \
  --v2-signing-enabled true \
  --v3-signing-enabled true \
  --out "$ROOT/SleepDream.apk" \
  "$WORK/aligned.apk"

rm -rf "$WORK"
ls -l "$ROOT/SleepDream.apk"
