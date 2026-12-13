#!/usr/bin/env bash
# Repack built APKs after manifest/classes7-only changes (no full smali recompile).
set -euo pipefail
cd "$(dirname "$0")"
KS=.modwork/sign.keystore
BT=~/android-sdk/build-tools/34.0.0
mkdir -p .modwork/repack
for v in clone clone1 clone2 clone3 clone4; do
  OUT="aura-mod-$v"
  echo "=== repack $OUT ==="
  rm -rf ".modwork/repack/$OUT"
  apktool d -s -f -o ".modwork/repack/$OUT" "dist/$OUT.apk" >/dev/null
  python3 - "$OUT" <<'PY'
import pathlib, re, sys
out = sys.argv[1]
root = pathlib.Path('.modwork/repack') / out
p = root / 'AndroidManifest.xml'
s = p.read_text()
pat = (r'<activity android:exported="true" android:label="Muse Room" '
       r'android:name="com\.facebook\.aura\.mod\.ModMainActivity">\s*'
       r'<intent-filter>.*?</intent-filter>\s*</activity>')
s2, n = re.subn(pat,
    '<activity android:exported="false" android:name="com.facebook.aura.mod.ModMainActivity"/>',
    s, count=1, flags=re.S)
if n:
    p.write_text(s2)
    print(' launcher removed ->', out)
else:
    print(' no launcher present (already clean) ->', out)
PY
  cp .modwork/newdex/classes.dex ".modwork/repack/$OUT/classes7.dex"
  if ! apktool -JXmx2048M b ".modwork/repack/$OUT" -o ".modwork/repack/$OUT-unsigned.apk" > ".modwork/repack/$OUT.log" 2>&1; then
    echo "BUILD FAILED $OUT"; tail -20 ".modwork/repack/$OUT.log"; exit 1
  fi
  python3 scripts/zipalign.py ".modwork/repack/$OUT-unsigned.apk" ".modwork/repack/$OUT-aligned.apk"
  apksigner sign --ks "$KS" --ks-pass pass:android --key-pass pass:android \
    --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled false \
    --out "dist/$OUT.apk" ".modwork/repack/$OUT-aligned.apk"
  "$BT/aapt2" dump badging "dist/$OUT.apk" | grep launchable | head -3
done
echo "REPACK OK"
