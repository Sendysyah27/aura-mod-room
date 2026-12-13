# Muse Room Mod (base: com.facebook.aura)

## Root-level patches (smali, source asli)

`build-mod.sh` otomatis memakai `../full-decoded` bila ada. Terapkan patch root dengan:

```bash
apktool d -f -o ../full-decoded original-com.facebook.aura.apk
python3 scripts/patch_native_smali.py ../full-decoded
bash build-mod.sh original-com.facebook.aura.apk clone clone1 clone2 clone3 clone4
```

Yang dipatch di dex asli:
- **Cap remembered accounts 5 → 25** (`AuraRememberedAccountsStore.writeAccounts`)
- **Nav registry**: key `0x7f` → `MuseRoomEntryProvider` (`X/801.A0Z` + `A0n`), jadi Muse Room jadi destination di graph navigasi Compose Muse
- **Subscription name gate**: `NeedsName` langsung `onNavigate` (lewati hold dialog)
- **Connector default Ask → Allow**: `PermissionDefaultMode.fromWire` selalu `AUTO_ALLOW`
  dan fallback `ConnectorPermissionMode.ASK → ALLOW`, jadi dropdown *Ask* di halaman
  Permissions tidak muncul lagi (connector + web access + per-connector)
- Permission auto-approve room-scoped via `HatchAgentPermissionsRepository.decideApproval`
  + toggle **Always Allow konektor** di menu pill: memilih opsi `alwaysScope`
  (grant permanen) ketimbang one-time saat kartu permission konektor muncul di room.
  Toggle disimpan di prefs `aura_mod_prefs / always_allow`. Ini mengubah keputusan
  approval Muse, bukan izin runtime Android (tetap dari Settings → Permissions).
- Internal Settings / MC Debug dibuka lewat menu panjang pill *Muse Room* di layar utama Muse native
- Worker lintas-clone + auto-approve + pill in-app (lihat sebelumnya)

Modifikasi APK **Muse asli (`com.facebook.aura`) yang diambil dari device sendiri**,
disuntik Room Relay pilot: agent-agent (tiap agent terikat ke satu install Muse)
diskusi bergiliran sesuai tugasnya — pilot menyalin prompt ke Muse agent tsb,
menempel reply balik ke room, loop sampai ronde/moderator selesai.

Bukan app terpisah, bukan WebView meta.ai: kode yang kena mod adalah APK Muse
asli itu sendiri (launcher kedua **Muse Room** di APK yang sama).

## Multi-account (maks 5)
Satu akun Muse = satu install. Varian package yang dibangun script ini:

| Install | Package |
|---|---|
| Muse asli | `com.facebook.aura` |
| Mod clone | `com.facebook.aura.clone` |
| Mod clone 1 | `com.facebook.aura.clone1` |
| Mod clone 2 | `com.facebook.aura.clone2` |
| Mod clone 3 | `com.facebook.aura.clone3` |

Login tiap install dilakukan sendiri di app Muse-nya (native login asli).
Di room, tiap agent dipetakan ke satu target install.

## Build (lokal, dari base.apk device lu)
Butuh: Android SDK (platform 34 + build-tools 34), apktool, JDK 17.

```bash
# ambil base dari device yang sudah terinstall com.facebook.aura, mis:
cp "$(pm path com.facebook.aura | sed 's/package://')" ../original-com.facebook.aura.apk

bash build-mod.sh ../original-com.facebook.aura.apk clone clone1 clone2 clone3
# -> dist/aura-mod-clone.apk, aura-mod-clone1.apk, ...
```

Pipeline: decode `-s` (dex asli utuh) → fix resource `$` → compile `mod-src` ke
`classes7.dex` → inject activity ke manifest → rename package/authorities per
varian → apktool rebuild → zipalign → sign.

base.apk **tidak pernah** ikut repo (APK Meta proprietary + signing CI tidak
punya base-nya); GitHub Actions di sini hanya compile-check dex mod-nya.

## Pakai
1. Install varian sebanyak akun yang mau dipakai (login native di tiap install).
2. Buka **Muse Room** (ikon kedua) → izinkan notifikasi.
3. Target Akun: cek 5 package terdeteksi.
4. Agent: nama + tugas tetap + target install.
5. Room: tugas utama, anggota, ronde, mode Pilot/Auto, moderator.
6. LIVE: **Salin Prompt & Buka Muse** agent giliran → tempel & kirim di Muse →
   salin balasan → tempel balik di room → **Simpan Reply & Lanjut**.
   Pilot bisa ganti Perintah Utama, inject pesan, skip, paksa agent bicara,
   `@pilot` dari agent berhenti sopan menunggu arahan. Simpulan moderator
   di akhir (relay juga). Export transkrip ke `Download/MuseRoom/*.txt`.

## Risiko jujur
- APK hasil resign bukan signature Meta: sebagian fitur Muse bisa menolak
  (login native, integrity check). Smoke-test install pertama yang menentukan.
- Rename package hanya menyentuh manifest package/authorities/permission;
  string package yang ter-hardcode di dalam dex/native Meta bisa bikin
  sebagian fitur clone error.
- Resource ID dijaga tetap lewat `public.xml` apktool; kalau ada library
  native yang lookup resource by name, bisa meleset.
