#!/usr/bin/env python3
"""Inject mod activities (incl. second LAUNCHER 'Muse Room') into decoded manifest."""
import re
import sys

path = sys.argv[1]
text = open(path, encoding="utf-8").read()

BLOCK = """
        <!-- Muse Room mod injections -->
        <activity android:name="com.facebook.aura.mod.ModMainActivity" android:exported="true" android:label="Muse Room">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>
        <activity android:name="com.facebook.aura.mod.TargetActivity" android:exported="false" />
        <activity android:name="com.facebook.aura.mod.ModAgentActivity" android:exported="false" />
        <activity android:name="com.facebook.aura.mod.ModRoomListActivity" android:exported="false" />
        <activity android:name="com.facebook.aura.mod.ModRoomActivity" android:exported="false" />
        <activity android:name="com.facebook.aura.mod.BroadcastActivity" android:exported="false" />
        <activity android:name="com.facebook.aura.mod.WorkerActivity" android:exported="true" />
        <provider android:name="com.facebook.aura.mod.ModInitProvider" android:authorities="com.facebook.aura.modinit" android:exported="false" />
"""

# aapt2 turns these (even empty) into isSplitRequired=true in the binary
# manifest, which makes PackageManager reject the standalone APK as
# "isn't compatible" (treated as a split bundle needing its splits).
for attr in ("android:requiredSplitTypes", "android:splitTypes", "android:isSplitRequired"):
    text = re.sub(r'\s+' + re.escape(attr) + r'="[^"]*"', "", text)
print("stripped split attributes")

if "com.facebook.aura.mod.ModMainActivity" not in text:
    if "</application>" not in text:
        print("ERROR: </application> not found")
        sys.exit(1)
    text = text.replace("</application>", BLOCK + "    </application>", 1)
    print("injected mod activities")
else:
    print("already injected, skip")

if "android.permission.POST_NOTIFICATIONS" not in text:
    text = text.replace("<application",
                        '<uses-permission android:name="android.permission.POST_NOTIFICATIONS" />\n    <application', 1)
    print("added POST_NOTIFICATIONS permission")

open(path, "w", encoding="utf-8").write(text)
print("manifest ok:", path)
