#!/usr/bin/env bash
# Swap patched classes1-6 dexes into existing built APKs (resources kept from the APK).
set -euo pipefail
cd "$(dirname "$0")"
KS=.modwork/sign.keystore
BT=~/android-sdk/build-tools/34.0.0
SRC=../patches/patched-dexes
mkdir -p .modwork/repack2
for v in clone clone1 clone2 clone3 clone4; do
  OUT="aura-mod-$v"
  echo "=== dex-swap $OUT ==="
  rm -rf ".modwork/repack2/$OUT"
  apktool d -s -f -o ".modwork/repack2/$OUT" "dist/$OUT.apk" >/dev/null
  for i in 1 2 3 4 5 6; do
    n="classes.dex"; [ "$i" -gt 1 ] && n="classes$i.dex"
    cp "$SRC/$n" ".modwork/repack2/$OUT/$n"
  done
  apktool -JXmx2048M b ".modwork/repack2/$OUT" -o ".modwork/repack2/$OUT-unsigned.apk" > ".modwork/repack2/$OUT.log" 2>&1 || { tail -15 ".modwork/repack2/$OUT.log"; exit 1; }
  python3 scripts/zipalign.py ".modwork/repack2/$OUT-unsigned.apk" ".modwork/repack2/$OUT-aligned.apk"
  apksigner sign --ks "$KS" --ks-pass pass:android --key-pass pass:android \
    --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled false \
    --out "dist/$OUT.apk" ".modwork/repack2/$OUT-aligned.apk"
  "$BT/aapt2" dump badging "dist/$OUT.apk" | grep launchable | head -1
done
echo "DEX SWAP OK"
