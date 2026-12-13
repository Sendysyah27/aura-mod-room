package com.facebook.aura.mod;

import android.app.Activity;
import android.app.Application;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

/**
 * Runs at clone startup (content providers init in-process before the app UI).
 * Registers an ActivityLifecycleCallbacks that drops a small "Muse Room"
 * pill onto Muse's own main screen — the in-app entry point to the mod hub,
 * visible without leaving Muse. Long-press the pill to hide it for that screen.
 */
public class ModInitProvider extends ContentProvider {

    private static boolean registered = false;

    @Override
    public boolean onCreate() {
        try {
            Application app = (Application) getContext().getApplicationContext();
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
                pill.setOnClickListener(v -> {
                    try {
                        Intent i = new Intent(a, ModMainActivity.class);
                        a.startActivity(i);
                    } catch (Throwable ignored) { }
                });
                pill.setOnLongClickListener(v -> {
                    pill.setVisibility(View.GONE);
                    return true;
                });
                decor.addView(pill);
            } catch (Throwable ignored) { }
        }

        @Override public void onActivityCreated(Activity a, Bundle b) { }
        @Override public void onActivityStarted(Activity a) { }
        @Override public void onActivityPaused(Activity a) { }
        @Override public void onActivityStopped(Activity a) { }
        @Override public void onActivitySaveInstanceState(Activity a, Bundle b) { }
        @Override public void onActivityDestroyed(Activity a) { }
    }

    @Override public Cursor query(Uri uri, String[] p, String s, String[] a, String o) { return null; }
    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues v) { return null; }
    @Override public int delete(Uri uri, String s, String[] a) { return 0; }
    @Override public int update(Uri uri, ContentValues v, String s, String[] a) { return 0; }
}
