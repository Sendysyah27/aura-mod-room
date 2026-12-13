package com.facebook.aura.mod;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Small programmatic UI helpers (framework views only, dark theme). */
final class Ui {
    static final int BG = Color.parseColor("#0E0B16");
    static final int CARD = Color.parseColor("#1B1626");
    static final int CARD2 = Color.parseColor("#241D33");
    static final int TEXT = Color.parseColor("#F3F0FF");
    static final int DIM = Color.parseColor("#B8AED6");
    static final int ACCENT = Color.parseColor("#8B5CF6");
    static final int GOOD = Color.parseColor("#34D399");
    static final int WARN = Color.parseColor("#FBBF24");
    static final int BAD = Color.parseColor("#F87171");

    private Ui() { }

    static int dp(Activity a, int v) {
        return (int) (v * a.getResources().getDisplayMetrics().density + 0.5f);
    }

    static LinearLayout screen(Activity a) {
        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setPadding(dp(a, 16), dp(a, 16), dp(a, 16), dp(a, 16));
        return root;
    }

    static ScrollViewWrap scrollWith(Activity a, View content) {
        ScrollViewWrap s = new ScrollViewWrap(a);
        s.setFillViewport(true);
        s.addView(content);
        return s;
    }

    /** Avoid depending on ScrollView import in callers' heads; thin wrapper. */
    static class ScrollViewWrap extends android.widget.ScrollView {
        ScrollViewWrap(Activity a) { super(a); }
    }

    static TextView title(Activity a, String t) {
        TextView v = new TextView(a);
        v.setText(t);
        v.setTextColor(TEXT);
        v.setTextSize(22);
        v.setTypeface(v.getTypeface(), android.graphics.Typeface.BOLD);
        return v;
    }

    static TextView body(Activity a, String t) {
        TextView v = new TextView(a);
        v.setText(t);
        v.setTextColor(TEXT);
        v.setTextSize(15);
        v.setLineSpacing(0, 1.15f);
        return v;
    }

    static TextView dim(Activity a, String t) {
        TextView v = body(a, t);
        v.setTextColor(DIM);
        v.setTextSize(13);
        return v;
    }

    static GradientDrawable rounded(int fill, int radiusDp, Activity a) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(a, radiusDp));
        return g;
    }

    static LinearLayout card(Activity a) {
        LinearLayout c = new LinearLayout(a);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(rounded(CARD, 14, a));
        int p = dp(a, 14);
        c.setPadding(p, p, p, p);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(a, 6), 0, dp(a, 6));
        c.setLayoutParams(lp);
        return c;
    }

    static EditText field(Activity a, String hint, boolean multiline) {
        EditText e = new EditText(a);
        e.setHint(hint);
        e.setHintTextColor(DIM);
        e.setTextColor(TEXT);
        e.setBackground(rounded(CARD2, 10, a));
        int p = dp(a, 10);
        e.setPadding(p, p, p, p);
        e.setTextSize(15);
        if (multiline) {
            e.setMinLines(3);
            e.setGravity(Gravity.TOP);
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(a, 6), 0, dp(a, 6));
        e.setLayoutParams(lp);
        return e;
    }

    static Button primary(Activity a, String t) {
        return button(a, t, ACCENT, Color.WHITE);
    }

    static Button ghost(Activity a, String t) {
        return button(a, t, CARD2, TEXT);
    }

    static Button danger(Activity a, String t) {
        return button(a, t, Color.parseColor("#7F1D1D"), Color.WHITE);
    }

    private static Button button(Activity a, String t, int fill, int color) {
        Button b = new Button(a);
        b.setText(t);
        b.setTextColor(color);
        b.setAllCaps(false);
        b.setTextSize(15);
        b.setBackground(rounded(fill, 10, a));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(a, 6), 0, dp(a, 6));
        b.setLayoutParams(lp);
        return b;
    }

    /** Purple-to-teal diagonal gradient like the reference app. */
    static GradientDrawable gradientBg() {
        GradientDrawable g = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{Color.parseColor("#3B1178"), Color.parseColor("#17102E"), Color.parseColor("#063A3A")});
        return g;
    }

    static GradientDrawable pillBg(int fill, Activity a) {
        return rounded(fill, 28, a);
    }

    /** Bottom pill navigation: Accounts / Rooms / Broadcast / Targets. */
    static LinearLayout bottomNav(Activity a, String current) {
        LinearLayout nav = new LinearLayout(a);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setBackground(rounded(Color.parseColor("#14101F"), 28, a));
        int p = dp(a, 6);
        nav.setPadding(p, p, p, p);
        LinearLayout.LayoutParams navLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        navLp.setMargins(dp(a, 10), dp(a, 6), dp(a, 10), dp(a, 10));
        nav.setLayoutParams(navLp);
        nav.addView(navBtn(a, "Accounts", "accounts".equals(current), ModMainActivity.class));
        nav.addView(navBtn(a, "Rooms", "rooms".equals(current), ModRoomListActivity.class));
        nav.addView(navBtn(a, "Broadcast", "broadcast".equals(current), BroadcastActivity.class));
        nav.addView(navBtn(a, "Targets", "targets".equals(current), TargetActivity.class));
        return nav;
    }

    private static Button navBtn(Activity a, String label, boolean active, Class<?> target) {
        Button b = new Button(a);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(13);
        b.setTextColor(active ? Color.WHITE : DIM);
        b.setBackground(rounded(active ? ACCENT : Color.TRANSPARENT, 20, a));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(dp(a, 2), 0, dp(a, 2), 0);
        b.setLayoutParams(lp);
        b.setOnClickListener(v -> {
            if (active) return;
            Intent i = new Intent(a, target);
            i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            a.startActivity(i);
        });
        return b;
    }

    static void space(Activity a, ViewGroup parent, int dpv) {
        View v = new View(a);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(a, dpv));
        v.setLayoutParams(lp);
        parent.addView(v);
    }
}
