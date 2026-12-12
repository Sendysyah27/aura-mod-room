package com.facebook.aura.mod;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;

/** Opens the real Muse main activity inside a target aura install (any variant package). */
public final class MuseLauncher {

    public static final String MAIN_ACTIVITY = "com.facebook.aura.main.AuraMainActivity";

    private MuseLauncher() { }

    /** Returns null on success, an error message otherwise. */
    public static String openMuse(Context ctx, String pkg) {
        if (pkg == null || pkg.trim().isEmpty()) return "Package target kosong";
        pkg = pkg.trim();
        try {
            ctx.getPackageManager().getPackageInfo(pkg, 0);
        } catch (PackageManager.NameNotFoundException e) {
            return "Belum terinstall: " + pkg + " (install varian Muse-nya dulu)";
        }
        Intent explicit = new Intent();
        explicit.setComponent(new ComponentName(pkg, MAIN_ACTIVITY));
        explicit.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            ctx.startActivity(explicit);
            return null;
        } catch (Exception e) {
            Intent launch = ctx.getPackageManager().getLaunchIntentForPackage(pkg);
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    ctx.startActivity(launch);
                    return null;
                } catch (Exception e2) {
                    return "Gagal membuka " + pkg + ": " + e2.getMessage();
                }
            }
            return "Tidak bisa membuka " + pkg + ": " + e.getMessage();
        }
    }

    public static boolean isInstalled(Context ctx, String pkg) {
        if (pkg == null || pkg.trim().isEmpty()) return false;
        try {
            ctx.getPackageManager().getPackageInfo(pkg.trim(), 0);
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
