package com.facebook.aura.mod;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Application;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Runs at clone startup (content providers init in-process). Drops a small
 * "Muse Room" pill onto Muse's own main screen and tracks the last resumed
 * activity (used by the native nav destination to launch the hub).
 * Long-press the pill: menu with Muse Room home / Internal Settings / MC Debug / hide.
 */
public class ModInitProvider extends ContentProvider {

    private static boolean registered = false;
    private static WeakReference<Activity> lastActivityRef;

    public static Activity lastActivity() {
        return lastActivityRef == null ? null : lastActivityRef.get();
    }

    @Override
    public boolean onCreate() {
        try {
            Context ctx = getContext().getApplicationContext();
            SharedPreferences prefs = ctx.getSharedPreferences("aura_mod_prefs", Context.MODE_PRIVATE);
            HatchBridge.preferAlwaysAllow = prefs.getBoolean("always_allow", false);
            Application app = (Application) ctx;
            if (!registered) {
                app.registerActivityLifecycleCallbacks(new PillCallbacks());
                registered = true;
            }
        } catch (Throwable ignored) { }
        return true;
    }

    private static final class PillCallbacks implements Application.ActivityLifecycleCallbacks {
        @Override
        public void onActivityResumed(Activity a) {
            lastActivityRef = new WeakReference<>(a);
            try {
                if (!"com.facebook.aura.main.AuraMainActivity".equals(a.getClass().getName())) return;
                FrameLayout decor = (FrameLayout) a.getWindow().getDecorView();
                if (decor.findViewWithTag("mux_room_pill") != null) return;
                decor.post(() -> addPill(a, decor));
            } catch (Throwable ignored) { }
        }

        private void addPill(Activity a, FrameLayout decor) {
            try {
                if (decor.findViewWithTag("mux_room_pill") != null) return;
                TextView pill = new TextView(a);
                pill.setText("Muse Room");
                pill.setTextColor(Color.WHITE);
                pill.setTextSize(13);
                pill.setTypeface(pill.getTypeface(), android.graphics.Typeface.BOLD);
                pill.setBackground(Ui.pillBg(Ui.ACCENT, a));
                int ph = Ui.dp(a, 14), pv = Ui.dp(a, 8);
                pill.setPadding(ph, pv, ph, pv);
                pill.setTag("mux_room_pill");
                FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.gravity = Gravity.BOTTOM | Gravity.END;
                int m = Ui.dp(a, 14);
                lp.setMargins(m, m, m, Ui.dp(a, 108));
                pill.setLayoutParams(lp);
                pill.setOnClickListener(v -> tryNavigate(a, a,
                        MuseRoomScreenKey.INSTANCE, "Muse Room"));
                pill.setOnLongClickListener(v -> {
                    showPillMenu(a, pill);
                    return true;
                });
                decor.addView(pill);
            } catch (Throwable ignored) { }
        }

        private void showPillMenu(Activity a, TextView pill) {
            SharedPreferences prefs = a.getSharedPreferences("aura_mod_prefs", Context.MODE_PRIVATE);
            String always = prefs.getBoolean("always_allow", false) ? "ON" : "OFF";
            String[] items = {
                    "Muse Room Home",
                    "Always Allow konektor: " + always + " (tap ganti)",
                    "Internal Settings (native)",
                    "MC Debug (native)",
                    "Sembunyikan pill",
            };
            new AlertDialog.Builder(a)
                    .setTitle("Muse Room")
                    .setItems(items, (d, w) -> {
                        switch (w) {
                            case 0:
                                tryNavigate(a, a, MuseRoomScreenKey.INSTANCE, "Muse Room");
                                break;
                            case 1: {
                                boolean next = !prefs.getBoolean("always_allow", false);
                                prefs.edit().putBoolean("always_allow", next).apply();
                                HatchBridge.preferAlwaysAllow = next;
                                Toast.makeText(a, "Always Allow konektor: " + (next ? "ON" : "OFF"),
                                        Toast.LENGTH_LONG).show();
                                break;
                            }
                            case 2:
                                tryNavigate(a, "com.facebook.aura.navigation.key.AuraInternalSettingsScreenKey",
                                        "Internal Settings");
                                break;
                            case 3:
                                tryNavigate(a, "com.facebook.aura.navigation.key.AuraMCDebugScreenKey",
                                        "MC Debug");
                                break;
                            default:
                                pill.setVisibility(View.GONE);
                                break;
                        }
                    })
                    .show();
        }

        private void tryNavigate(Activity a, String keyFqcn, String label) {
            tryNavigate(a, a, instantiateKey(keyFqcn), label);
        }

        private void tryNavigate(Activity a, Object target, Object key, String label) {
            String result;
            try {
                if (key == null) {
                    result = label + ": key tidak ketemu";
                } else if (tryNavigateOn(a, target, key)) {
                    result = label + " dibuka";
                } else {
                    result = label + ": nav controller tidak ketemu di activity";
                }
            } catch (Throwable e) {
                result = label + " gagal: " + e;
            }
            Toast.makeText(a, result, Toast.LENGTH_LONG).show();
        }

        private Object instantiateKey(String fqcn) {
            try {
                Class<?> c = Class.forName(fqcn);
                try {
                    Field f = c.getField("INSTANCE");
                    return f.get(null);
                } catch (Throwable ignored) { }
                Constructor<?> ctor = c.getDeclaredConstructor();
                ctor.setAccessible(true);
                return ctor.newInstance();
            } catch (Throwable e) {
                return null;
            }
        }

        private boolean tryNavigateOn(Activity a, Object target, Object key) {
            // Direct navigate methods on the candidate object.
            for (Method m : target.getClass().getMethods()) {
                if (!"navigate".equals(m.getName())) continue;
                if (m.getParameterCount() != 1) continue;
                Class<?> pt = m.getParameterTypes()[0];
                if (!pt.isAssignableFrom(key.getClass())) continue;
                try {
                    m.invoke(target, key);
                    return true;
                } catch (Throwable ignored) { }
            }
            // Walk activity fields looking for a nav-controller-like object.
            Class<?> c = a.getClass();
            while (c != null) {
                for (Field f : c.getDeclaredFields()) {
                    Object v;
                    try {
                        f.setAccessible(true);
                        v = f.get(target);
                    } catch (Throwable ignored) {
                        continue;
                    }
                    if (v == null || v == target) continue;
                    if (tryNavigateOnShallow(v, key)) return true;
                }
                c = c.getSuperclass();
            }
            return false;
        }

        private boolean tryNavigateOnShallow(Object target, Object key) {
            for (Method m : target.getClass().getMethods()) {
                if (!"navigate".equals(m.getName())) continue;
                if (m.getParameterCount() != 1) continue;
                Class<?> pt = m.getParameterTypes()[0];
                if (!pt.isAssignableFrom(key.getClass())) continue;
                try {
                    m.invoke(target, key);
                    return true;
                } catch (Throwable ignored) { }
            }
            return false;
        }

        @Override public void onActivityCreated(Activity a, Bundle b) { }
        @Override public void onActivityStarted(Activity a) { }
        @Override public void onActivityPaused(Activity a) { }
        @Override public void onActivityStopped(Activity a) { }
        @Override public void onActivitySaveInstanceState(Activity a, Bundle b) { }
        @Override public void onActivityDestroyed(Activity a) {
            if (lastActivityRef != null && lastActivityRef.get() == a) lastActivityRef = null;
        }
    }

    @Override public Cursor query(Uri uri, String[] p, String s, String[] a, String o) { return null; }
    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues v) { return null; }
    @Override public int delete(Uri uri, String s, String[] a) { return 0; }
    @Override public int update(Uri uri, ContentValues v, String s, String[] a) { return 0; }
}
