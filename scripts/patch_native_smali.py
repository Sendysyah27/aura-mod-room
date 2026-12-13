#!/usr/bin/env python3
"""Apply root-level smali patches to a full apktool decode of com.facebook.aura.

Usage:
    python3 scripts/patch_native_smali.py ../full-decoded

Patches (idempotent):
  1. Remembered accounts cap 5 -> 25 (AuraRememberedAccountsStore.writeAccounts)
  2. Nav registry: new key 0x7f -> MuseRoomEntryProvider (X/801.A0Z + A0n)
  3. Subscription name gate: NeedsName -> onNavigate (skip name hold UI)
  4. Connector defaults: PermissionDefaultMode.fromWire -> AUTO_ALLOW and
     connector permission fallback ASK -> ALLOW (no Ask dropdowns)
"""
import pathlib
import re
import sys

root = pathlib.Path(sys.argv[1])

# 1) account cap
p = root / "smali_classes2/com/facebook/aura/login/credentials/AuraRememberedAccountsStore.smali"
s = p.read_text()
if "const/4 v0, 0x5" in s:
    s = s.replace("const/4 v0, 0x5", "const/16 v0, 0x19", 1)
    p.write_text(s)
    print("cap: 5 -> 25")
else:
    print("cap: already patched")

# 2) nav registry
p = root / "smali_classes3/X/801.smali"
s = p.read_text()
if "MuseRoomEntryProvider" not in s:
    start = s.index(".method public static A0Z(ILX/5rn;)V")
    end = s.index(".end method", start)
    body = s[start:end]
    marker = "    :pswitch_data_0\n"
    assert marker in body
    case = (
        "    :pswitch_7f\n"
        "    sget-object p0, Lcom/facebook/aura/mod/MuseRoomEntryProvider;"
        "->INSTANCE:Lcom/facebook/aura/mod/MuseRoomEntryProvider;\n"
        "    invoke-virtual {p0, p1},"
        "Lcom/facebook/aura/mod/MuseRoomEntryProvider;->provideEntry(LX/5rn;)V\n"
        "    return-void\n\n"
    )
    body = body.replace(marker, case + marker, 1)
    pm = re.search(
        r"(\.packed-switch 0x0\n(?:.*\n)*?)((?:\s+:pswitch_[0-9a-f]+\n)+)"
        r"(\s+\.end packed-switch)", body)
    assert pm
    entries = pm.group(2)
    if ":pswitch_7f" not in entries:
        body = body[:pm.start(2)] + entries + "        :pswitch_7f\n" + body[pm.end(2):]
    s = s[:start] + body + s[end:]

    a0n_start = s.index(".method public static A0n()[I")
    a0n_end = s.index(".end method", a0n_start)
    a0n = s[a0n_start:a0n_end]
    a0n = a0n.replace("const/16 v0, 0x7f", "const/16 v0, 0x80")
    a0n = a0n.replace("    .end array-data", "        0x7f\n    .end array-data", 1)
    s = s[:a0n_start] + a0n + s[a0n_end:]
    p.write_text(s)
    print("nav: key 0x7f -> MuseRoomEntryProvider")
else:
    print("nav: already patched")

# 3) subscription name gate
p = root / (
    "smali_classes4/com/facebook/aura/subscription/view/"
    "AuraSubscriptionPaywallBottomSheetKt$PaywallFooter$dispatchPurchase$1$1.smali")
s = p.read_text()
if "skip the name-gate hold" not in s:
    needle = (
        "    if-eqz v0, :cond_1\n\n    .line 18\n    .line 19\n"
        "    iget-object v0, p0, "
        "Lcom/facebook/aura/subscription/view/"
        "AuraSubscriptionPaywallBottomSheetKt$PaywallFooter$dispatchPurchase$1$1;"
        "->$nameGate:Lcom/facebook/aura/subscription/view/NameGate;\n"
    )
    assert needle in s
    inject = (
        "    if-eqz v0, :cond_1\n\n"
        "    # Muse Room patch: skip the name-gate hold, navigate straight through.\n"
        "    iget-object v0, p0, "
        "Lcom/facebook/aura/subscription/view/"
        "AuraSubscriptionPaywallBottomSheetKt$PaywallFooter$dispatchPurchase$1$1;"
        "->$nameGate:Lcom/facebook/aura/subscription/view/NameGate;\n"
        "    iget-object v0, v0, "
        "Lcom/facebook/aura/subscription/view/NameGate;"
        "->onNavigate:Lkotlin/jvm/functions/Function0;\n"
        "    goto :goto_0\n\n" + needle.split("if-eqz v0, :cond_1\n\n", 1)[1]
    )
    s = s.replace(needle, inject, 1)
    p.write_text(s)
    print("gate: NeedsName -> onNavigate")
else:
    print("gate: already patched")

# 4) connector defaults: never resolve to ASK
p = root / ("smali_classes3/com/facebook/aura/permissions/defaults/"
            "PermissionDefaultMode$Companion.smali")
s = p.read_text()
if "Muse Room auto-allow" not in s:
    needle = ".method public final fromWire(Ljava/lang/String;)Lcom/facebook/aura/permissions/defaults/PermissionDefaultMode;\n    .locals 2\n"
    assert needle in s
    s = s.replace(needle, needle + (
        "\n    # Muse Room auto-allow: every connector/network default resolves to AUTO_ALLOW\n"
        "    sget-object v0, Lcom/facebook/aura/permissions/defaults/"
        "PermissionDefaultMode;->AUTO_ALLOW:"
        "Lcom/facebook/aura/permissions/defaults/PermissionDefaultMode;\n"
        "    return-object v0\n"), 1)
    p.write_text(s)
    print("defaults: fromWire -> AUTO_ALLOW")
else:
    print("defaults: already patched")

p = root / "smali_classes3/com/facebook/aura/agentpermission/LocalDeviceConnectorKt.smali"
s = p.read_text()
n = s.count("ConnectorPermissionMode;->ASK:Lcom/facebook/aura/agentpermission/ConnectorPermissionMode;")
if n:
    s = s.replace("ConnectorPermissionMode;->ASK:Lcom/facebook/aura/agentpermission/ConnectorPermissionMode;",
                  "ConnectorPermissionMode;->ALLOW:Lcom/facebook/aura/agentpermission/ConnectorPermissionMode;")
    p.write_text(s)
    print(f"connector fallback: ASK -> ALLOW ({n} sites)")
else:
    print("connector fallback: already patched")
