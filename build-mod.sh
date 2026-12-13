#!/usr/bin/env bash
# Build modded Muse (com.facebook.aura) APK variants from YOUR OWN device base.apk.
#
# Usage:
#   bash build-mod.sh [base.apk] [variant ...]
#   variants: suffixes like clone clone1 clone2 clone3 (package com.facebook.aura.<suffix>),
#             "orig" keeps package com.facebook.aura (replacement install),
#             or a full package name containing dots.
# Defaults: BASE_APK=$SCRIPT_DIR/../original-com.facebook.aura.apk, variants "clone clone1 clone2 clone3"
#
# Pipeline per variant: template decode (apktool -s, $-resource fix) -> copy classes7.dex
# (compiled mod room) -> inject manifest activities -> rename package/authorities ->
# apktool b -> zipalign -> apksigner. Base APK is never committed anywhere.
set -euo pipefail
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
cd "$SCRIPT_DIR"

BASE_APK="${1:-$SCRIPT_DIR/../original-com.facebook.aura.apk}"
shift || true
VARIANTS=("$@")
if [ ${#VARIANTS[@]} -eq 0 ]; then VARIANTS=(clone clone1 clone2 clone3); fi
[ -f "$BASE_APK" ] || { echo "base.apk not found: $BASE_APK"; exit 1; }

SDK="${ANDROID_HOME:-$HOME/android-sdk}"
PLATFORM=$(ls "$SDK/platforms" | sort -V | tail -1)
ANDROID_JAR="$SDK/platforms/$PLATFORM/android.jar"
BT=""
for d in $(ls -d "$SDK"/build-tools/* 2>/dev/null | sort -Vr); do
  if [ -x "$d/aapt2" ] && [ -x "$d/d8" ]; then BT="$d"; break; fi
done
[ -n "$BT" ] || { echo "build-tools with aapt2/d8 not found under $SDK/build-tools"; exit 1; }
ZIPALIGN="$BT/zipalign"
APKSIGNER_BIN="$BT/apksigner"; [ -x "$APKSIGNER_BIN" ] || APKSIGNER_BIN="$(command -v apksigner)"
echo "SDK=$SDK PLATFORM=$PLATFORM BT=$BT"
echo "BASE=$BASE_APK VARIANTS=${VARIANTS[*]}"

WORK="$SCRIPT_DIR/.modwork"
mkdir -p "$WORK" dist

# 1) Base tree. When a patched full decode exists (cap/nav smali patches),
# use it; otherwise fall back to the no-src template decode.
FULLDIR="${FULL_DECODE:-$SCRIPT_DIR/../full-decoded}"
if [ -d "$FULLDIR/smali" ] && [ -f "$FULLDIR/AndroidManifest.xml" ]; then
  TEMPLATE="$WORK/full-base"
  if [ ! -d "$TEMPLATE/res" ]; then
    echo "Using patched full-decode: $FULLDIR"
    rm -rf "$TEMPLATE"
    cp -a "$FULLDIR" "$TEMPLATE"
    python3 scripts/fix_resources.py "$TEMPLATE" >/dev/null
    python3 scripts/inject_manifest.py "$TEMPLATE/AndroidManifest.xml" >/dev/null
    rm -rf "$TEMPLATE/build"
  fi
else
  TEMPLATE="$WORK/template"
  if [ ! -d "$TEMPLATE/res" ]; then
    echo "Decoding base (no-src)..."
    rm -rf "$TEMPLATE"
    apktool d -s -f -o "$TEMPLATE" "$BASE_APK" >/dev/null
    python3 scripts/fix_resources.py "$TEMPLATE" >/dev/null
    rm -rf "$TEMPLATE/build"
  fi
fi

# 2) Compile mod sources -> classes7.dex
echo "Compiling mod dex..."
rm -rf "$WORK/modclasses" "$WORK/moddex"; mkdir -p "$WORK/modclasses" "$WORK/moddex"
find mod-src -name '*.java' > "$WORK/mod-sources.txt"
javac --release 17 -nowarn -cp "$ANDROID_JAR" -d "$WORK/modclasses" @"$WORK/mod-sources.txt"
# Compile-time stubs (X/*, com/facebook/aura/navigation/*) are only needed by
# javac: the real classes live in the app's own dexes. Excluding them keeps
# classes7.dex free of duplicate class definitions.
python3 - "$WORK" <<'PY'
import pathlib, sys
w = pathlib.Path(sys.argv[1])
out = []
for p in (w / 'modclasses').rglob('*.class'):
    rel = p.relative_to(w / 'modclasses').as_posix()
    if rel.startswith('X/') or rel.startswith('com/facebook/aura/navigation/'):
        continue
    out.append(str(p))
(w / 'mod-classlist.txt').write_text('\n'.join(out) + '\n')
print(f'd8 inputs: {len(out)} classes (stubs excluded)')
PY
"$BT/d8" --min-api 29 --lib "$ANDROID_JAR" --output "$WORK/moddex" @"$WORK/mod-classlist.txt"
[ -f "$WORK/moddex/classes.dex" ] || { echo "d8 produced no classes.dex"; exit 1; }

# 3) Signing key (stable across variants; generated once, keep it private!)
KS="${KEYSTORE:-$WORK/sign.keystore}"
if [ ! -f "$KS" ]; then
  keytool -genkeypair -keystore "$KS" -storepass android -keypass android \
    -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Android Debug,O=Android,C=US" >/dev/null 2>&1
fi

# 4) Per-variant assembly
for VAR in "${VARIANTS[@]}"; do
  if [ "$VAR" = "orig" ]; then PKG="com.facebook.aura"; OUTNAME="aura-mod-orig"
  elif [[ "$VAR" == *.* ]]; then PKG="$VAR"; OUTNAME="aura-mod-${VAR##*.}"
  else PKG="com.facebook.aura.$VAR"; OUTNAME="aura-mod-$VAR"; fi

  VW="$WORK/work-$OUTNAME"
  echo "=== Variant $PKG -> dist/$OUTNAME.apk ==="
  rm -rf "$VW"; cp -r "$TEMPLATE" "$VW"
  cp "$WORK/moddex/classes.dex" "$VW/classes7.dex"
  if [ ! -d "$FULLDIR/smali" ] || [ ! -d "$TEMPLATE/smali" ]; then
    python3 scripts/inject_manifest.py "$VW/AndroidManifest.xml" >/dev/null
  fi
  if [ "$PKG" != "com.facebook.aura" ]; then
    python3 scripts/rename_package.py "$VW/AndroidManifest.xml" "$PKG"
  fi
  if ! apktool -JXmx2048M b "$VW" -o "$WORK/$OUTNAME-unsigned.apk" >"$WORK/apktool-$OUTNAME.log" 2>&1; then
    echo "apktool build FAILED for $VAR:"; tail -20 "$WORK/apktool-$OUTNAME.log"; exit 1
  fi
  # NOTE: $SDK/build-tools/zipalign on this machine is a no-op shim (copies only);
  # use the bundled python aligner so STORED entries (arsc/libs) are really aligned.
  python3 scripts/zipalign.py "$WORK/$OUTNAME-unsigned.apk" "$WORK/$OUTNAME-aligned.apk"
  "$APKSIGNER_BIN" sign --ks "$KS" --ks-pass pass:android --key-pass pass:android \
    --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled false \
    --out "dist/$OUTNAME.apk" "$WORK/$OUTNAME-aligned.apk"
  "$APKSIGNER_BIN" verify --print-certs "dist/$OUTNAME.apk" 2>/dev/null | head -1 || true
  "$BT/aapt2" dump badging "dist/$OUTNAME.apk" 2>/dev/null | head -1 || true
  python3 -c "import zipfile;print('classes7.dex in apk:', 'classes7.dex' in zipfile.ZipFile('dist/$OUTNAME.apk').namelist())" || true
  rm -rf "$VW" "$WORK/$OUTNAME-unsigned.apk" "$WORK/$OUTNAME-aligned.apk"
done
echo "OK: $(ls -1 dist/*.apk | tr '\n' ' ')"
