#!/usr/bin/env python3
"""Fix apktool-decoded Meta resources: $-prefixed names are invalid for aapt2.
Rename files/references and keep original resource IDs via public.xml."""
import pathlib
import re
import sys

root = pathlib.Path(sys.argv[1])
res = root / "res"

renamed = 0
for p in sorted(res.rglob("*"), reverse=True):
    if p.is_file() and p.name.startswith("$"):
        new = p.with_name(p.name[1:])
        if new.exists():
            print("COLLISION", p, new)
            continue
        p.rename(new)
        renamed += 1
print(f"files renamed: {renamed}")

changed = 0
for p in list(res.rglob("*.xml")) + [root / "AndroidManifest.xml"]:
    if not p.exists():
        continue
    t = p.read_text(encoding="utf-8", errors="replace")
    nt = t.replace("/$", "/")
    nt = re.sub(r'(name=")\$', r"\1", nt)
    if nt != t:
        p.write_text(nt, encoding="utf-8")
        changed += 1
print(f"xml files fixed: {changed}")
