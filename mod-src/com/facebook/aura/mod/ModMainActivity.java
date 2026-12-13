package com.facebook.aura.mod;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Home: all Muse accounts in one place (inside the native Muse app). */
public class ModMainActivity extends Activity {

    private ModStore store;
    private LinearLayout accountList;
    private TextView roomsBadge;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new ModStore(this);
        requestNotifPermission();

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(Ui.gradientBg());

        ScrollView scroll = Ui.scrollWith(this, content());
        scroll.setBackground(Ui.gradientBg());
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        scroll.setLayoutParams(sLp);
        root.addView(scroll);
        root.addView(Ui.bottomNav(this, "accounts"));
        setContentView(root);
    }

    private LinearLayout content() {
        LinearLayout root = Ui.screen(this);
        root.setBackgroundColor(Color.TRANSPARENT);

        // Logo + title
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER);
        head.setOrientation(LinearLayout.VERTICAL);
        TextView logo = new TextView(this);
        logo.setText("m");
        logo.setTextColor(Color.WHITE);
        logo.setTextSize(26);
        logo.setTypeface(logo.getTypeface(), Typeface.BOLD_ITALIC);
        logo.setGravity(Gravity.CENTER);
        logo.setBackground(Ui.rounded(Color.parseColor("#7C3AED"), 16, this));
        int logoDp = Ui.dp(this, 60);
        LinearLayout.LayoutParams lgLp = new LinearLayout.LayoutParams(logoDp, logoDp);
        logo.setLayoutParams(lgLp);
        head.addView(logo);
        TextView title = new TextView(this);
        title.setText("MUSE ROOM");
        title.setTextColor(Ui.TEXT);
        title.setTextSize(28);
        title.setTypeface(title.getTypeface(), Typeface.BOLD);
        title.setLetterSpacing(0.18f);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tLp.setMargins(0, Ui.dp(this, 12), 0, 0);
        title.setLayoutParams(tLp);
        head.addView(title);
        TextView ver = pillText("PRO MOD", Ui.ACCENT);
        head.addView(ver);
        TextView sub = Ui.dim(this, "ALL YOUR ACCOUNTS, ONE PLACE");
        sub.setLetterSpacing(0.12f);
        sub.setGravity(Gravity.CENTER);
        head.addView(sub);
        root.addView(head);
        Ui.space(this, root, 10);

        // Big actions: Broadcast | Muse Talk (rooms)
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        Button broadcast = new Button(this);
        broadcast.setText("▶  Broadcast");
        broadcast.setAllCaps(false);
        broadcast.setTextSize(16);
        broadcast.setTextColor(Color.parseColor("#17102E"));
        broadcast.setBackground(Ui.pillBg(Color.WHITE, this));
        LinearLayout.LayoutParams b1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        b1.setMargins(0, 0, Ui.dp(this, 6), 0);
        broadcast.setLayoutParams(b1);
        broadcast.setOnClickListener(v -> startActivity(new Intent(this, BroadcastActivity.class)));
        actions.addView(broadcast);

        Button talk = new Button(this);
        talk.setAllCaps(false);
        talk.setTextSize(16);
        talk.setTextColor(Color.WHITE);
        talk.setBackground(Ui.pillBg(Color.parseColor("#3A2B58"), this));
        LinearLayout.LayoutParams b2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        b2.setMargins(Ui.dp(this, 6), 0, 0, 0);
        talk.setLayoutParams(b2);
        talk.setOnClickListener(v -> startActivity(new Intent(this, ModRoomListActivity.class)));
        actions.addView(talk);
        root.addView(actions);
        roomsBadge = talk;
        Ui.space(this, root, 12);

        // Agent shortcut
        Button agents = Ui.ghost(this, "Agent & Tugas");
        agents.setOnClickListener(v -> startActivity(new Intent(this, ModAgentActivity.class)));
        root.addView(agents);

        // Accounts
        accountList = new LinearLayout(this);
        accountList.setOrientation(LinearLayout.VERTICAL);
        root.addView(accountList);
        return root;
    }

    private TextView pillText(String text, int color) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextColor(Color.WHITE);
        v.setTextSize(11);
        v.setTypeface(v.getTypeface(), Typeface.BOLD);
        v.setLetterSpacing(0.15f);
        v.setBackground(Ui.pillBg(color, this));
        int ph = Ui.dp(this, 14), pv = Ui.dp(this, 4);
        v.setPadding(ph, pv, ph, pv);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, Ui.dp(this, 8), 0, Ui.dp(this, 6));
        v.setLayoutParams(lp);
        return v;
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (accountList != null) rebuildAccounts();
        if (roomsBadge != null) {
            int n = store.roomCount();
            roomsBadge.setText(n > 0 ? "💬  Muse Talk  " + n : "💬  Muse Talk");
        }
    }

    private void rebuildAccounts() {
        accountList.removeAllViews();
        boolean notif = notifGranted();
        for (ModStore.Target t : store.targets()) {
            boolean installed = MuseLauncher.isInstalled(this, t.pkg);
            boolean isSelf = getPackageName().equals(t.pkg);
            LinearLayout card = Ui.card(this);
            card.setBackground(Ui.rounded(Color.parseColor("#241D33"), 20, this));

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);

            TextView av = new TextView(this);
            av.setText(initials(t.label));
            av.setTextColor(Color.WHITE);
            av.setTextSize(16);
            av.setTypeface(av.getTypeface(), Typeface.BOLD);
            av.setGravity(Gravity.CENTER);
            android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
            g.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            g.setColor(avatarColor(t.idx));
            av.setBackground(g);
            int avDp = Ui.dp(this, 52);
            av.setLayoutParams(new LinearLayout.LayoutParams(avDp, avDp));
            row.addView(av);

            LinearLayout mid = new LinearLayout(this);
            mid.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams midLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            midLp.setMargins(Ui.dp(this, 12), 0, Ui.dp(this, 8), 0);
            mid.setLayoutParams(midLp);
            TextView name = Ui.body(this, t.label + (isSelf ? "  (host ini)" : ""));
            name.setTypeface(name.getTypeface(), Typeface.BOLD);
            mid.addView(name);
            String status = installed
                    ? (isSelf ? "●  Active — kamu di sini" : "●  Installed — siap relay")
                    : "○  Belum terinstall";
            TextView st = Ui.dim(this, status);
            st.setTextColor(installed ? Ui.GOOD : Ui.DIM);
            mid.addView(st);
            TextView pkg = Ui.dim(this, t.pkg);
            pkg.setTextSize(11);
            mid.addView(pkg);
            row.addView(mid);

            TextView edit = Ui.body(this, "Edit");
            edit.setTextColor(Ui.TEXT);
            edit.setPadding(Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 4), Ui.dp(this, 8));
            edit.setOnClickListener(v -> startActivity(new Intent(this, TargetActivity.class)));
            row.addView(edit);
            TextView dot = Ui.dim(this, "•");
            row.addView(dot);
            TextView reset = Ui.body(this, "Reset");
            reset.setTextColor(Ui.BAD);
            reset.setPadding(Ui.dp(this, 4), Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8));
            reset.setOnClickListener(v -> {
                store.saveTarget(t.idx, ModStore.DEFAULT_LABELS[t.idx - 1], ModStore.DEFAULT_PKGS[t.idx - 1]);
                rebuildAccounts();
            });
            row.addView(reset);
            card.addView(row);

            Button open = Ui.ghost(this, installed ? "Buka Muse ini" : "Belum terinstall");
            open.setEnabled(installed);
            open.setOnClickListener(v -> {
                String err = MuseLauncher.openMuse(this, t.pkg);
                if (err != null) android.widget.Toast.makeText(this, err, android.widget.Toast.LENGTH_LONG).show();
            });
            card.addView(open);
            accountList.addView(card);
        }

        // Add Account card (slots are fixed at 5, tap opens target editor)
        LinearLayout add = Ui.card(this);
        add.setBackground(Ui.rounded(Color.parseColor("#241D33"), 20, this));
        LinearLayout addRow = new LinearLayout(this);
        addRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView plus = new TextView(this);
        plus.setText("+");
        plus.setTextColor(Ui.TEXT);
        plus.setTextSize(24);
        plus.setGravity(Gravity.CENTER);
        plus.setBackground(Ui.pillBg(Color.TRANSPARENT, this));
        int pd = Ui.dp(this, 52);
        plus.setLayoutParams(new LinearLayout.LayoutParams(pd, pd));
        addRow.addView(plus);
        LinearLayout addMid = new LinearLayout(this);
        addMid.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams amLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        amLp.setMargins(Ui.dp(this, 12), 0, 0, 0);
        addMid.setLayoutParams(amLp);
        addMid.addView(Ui.body(this, "Add Account"));
        addMid.addView(Ui.dim(this, "Tap to sign in a new account (maks 5)"));
        addRow.addView(addMid);
        add.addView(addRow);
        add.setOnClickListener(v -> startActivity(new Intent(this, TargetActivity.class)));
        accountList.addView(add);

        if (!notifGranted()) {
            accountList.addView(Ui.dim(this, "○ Izin notifikasi belum aktif — tap tombol di Target/Settings untuk izinkan. "
                    + "Notif dipakai saat room selesai."));
        }
    }

    private static String initials(String s) {
        if (s == null || s.trim().isEmpty()) return "?";
        StringBuilder sb = new StringBuilder();
        for (String w : s.trim().split("\\s+")) {
            if (sb.length() >= 2) break;
            sb.append(Character.toUpperCase(w.charAt(0)));
        }
        return sb.toString();
    }

    private static int avatarColor(int idx) {
        int[] colors = {0xFF8B5CF6, 0xFF38BDF8, 0xFFF472B6, 0xFF34D399, 0xFFFBBF24};
        return colors[Math.abs(idx - 1) % colors.length];
    }

    private boolean notifGranted() {
        if (Build.VERSION.SDK_INT < 33) return true;
        return checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void requestNotifPermission() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 7);
        }
    }

    @Override
    protected void onDestroy() {
        if (store != null) store.closeQuietly();
        super.onDestroy();
    }
}
