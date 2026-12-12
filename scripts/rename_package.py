#!/usr/bin/env python3
"""Rename APK package for a clone variant WITHOUT touching code class names.

Renames only:
  - manifest package= attribute
  - android:authorities values (prefix)
  - custom permission constants (com.facebook.aura.permission.* and
    com.facebook.aura.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION) in
    android:name / android:permission attributes
Class FQCNs (AuraApplication, AuraMainActivity, services...) stay untouched:
they must match the classes inside the dex files.
"""
import re
import sys

path, newpkg = sys.argv[1], sys.argv[2]
text = open(path, encoding="utf-8").read()
orig = text

text, n1 = re.subn(r'package="com\.facebook\.aura"', f'package="{newpkg}"', text)
text, n2 = re.subn(r'(android:authorities=")com\.facebook\.aura(?=[.")])', r"\g<1>" + newpkg, text)
text, n3 = re.subn(
    r'((?:android:(?:name|permission)=")com\.facebook\.aura\.)(?=permission\.|DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION)',
    r"\g<1>".replace("com.facebook.aura.", newpkg + "."), text)

open(path, "w", encoding="utf-8").write(text)
print(f"renamed package -> {newpkg}: attr={n1} authorities={n2} permissions={n3}")
if text == orig:
    print("WARNING: no changes made")
