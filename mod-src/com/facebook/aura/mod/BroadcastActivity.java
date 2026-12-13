package com.facebook.aura.mod;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;

/** Broadcast: one message to many accounts (native for this host, relay for clones). */
public class BroadcastActivity extends Activity {

    private ModStore store;
    private LinearLayout targetList;
    private LinearLayout resultList;
    private EditText msgField;
    private Button sendBtn;
    private Button nextBtn;
    private TextView countView;
    private final Map<Integer, CheckBox> checks = new HashMap<>();
    private final Map<Integer, String> statusByTarget = new HashMap<>();
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean broadcasting = false;
    private volatile CountDownLatch resumeLatch;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new ModStore(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(Ui.gradientBg());

        ScrollView scroll = Ui.scrollWith(this, content());
        scroll.setBackground(Ui.gradientBg());
        scroll.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        root.addView(scroll);
        root.addView(Ui.bottomNav(this, "broadcast"));
        setContentView(root);
    }

    private LinearLayout content() {
        LinearLayout root = Ui.screen(this);
        root.setBackgroundColor(Color.TRANSPARENT);

        // Header: back circle + title
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = new TextView(this);
        back.setText("‹");
        back.setTextColor(Ui.TEXT);
        back.setTextSize(26);
        back.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(Color.parseColor("#3A2B58"));
        back.setBackground(bg);
        int bd = Ui.dp(this, 44);
        back.setLayoutParams(new LinearLayout.LayoutParams(bd, bd));
        back.setOnClickListener(v -> finish());
        head.addView(back);
        LinearLayout ht = new LinearLayout(this);
        ht.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams htLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        htLp.setMargins(Ui.dp(this, 12), 0, 0, 0);
        ht.setLayoutParams(htLp);
        TextView title = new TextView(this);
        title.setText("BROADCAST");
        title.setTextColor(Ui.TEXT);
        title.setTextSize(22);
        title.setTypeface(title.getTypeface(), Typeface.BOLD);
        title.setLetterSpacing(0.16f);
        ht.addView(title);
        TextView sub = Ui.dim(this, "ONE MESSAGE TO MANY ACCOUNTS");
        sub.setLetterSpacing(0.1f);
        ht.addView(sub);
        head.addView(ht);
        root.addView(head);
        Ui.space(this, root, 12);

        msgField = Ui.field(this, "Write a broadcast message...", true);
        root.addView(msgField);

        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        chips.addView(quickChip("Check Muse Talk",
                "Tes responsivitas: balas singkat siapa kamu, tugasmu, dan statusmu sekarang."));
        chips.addView(quickChip("Report Progress",
                "Lapor progress tugasmu saat ini dalam 2-3 kalimat, termasuk kendala kalau ada."));
        chips.addView(quickChip("Check Stock",
                "Sebutkan status stok/inventaris terakhirmu kalau ada. Kalau tidak ada data, bilang tidak ada."));
        root.addView(chips);
        Ui.space(this, root, 10);

        LinearLayout chooseHead = new LinearLayout(this);
        chooseHead.setGravity(Gravity.CENTER_VERTICAL);
        TextView choose = Ui.body(this, "Choose target accounts");
        LinearLayout.LayoutParams chLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        choose.setLayoutParams(chLp);
        chooseHead.addView(choose);
        countView = Ui.dim(this, "0 selected");
        chooseHead.addView(countView);
        TextView all = Ui.body(this, "  Semua");
        all.setTextColor(Ui.ACCENT);
        all.setOnClickListener(v -> {
            boolean anyUnchecked = false;
            for (CheckBox cb : checks.values()) if (!cb.isChecked()) anyUnchecked = true;
            for (CheckBox cb : checks.values()) cb.setChecked(anyUnchecked);
            refreshSendState();
        });
        chooseHead.addView(all);
        root.addView(chooseHead);
        Ui.space(this, root, 4);

        targetList = new LinearLayout(this);
        targetList.setOrientation(LinearLayout.VERTICAL);
        root.addView(targetList);

        resultList = new LinearLayout(this);
        resultList.setOrientation(LinearLayout.VERTICAL);
        root.addView(resultList);

        Ui.space(this, root, 8);
        sendBtn = new Button(this);
        sendBtn.setText("Send");
        sendBtn.setAllCaps(false);
        sendBtn.setTextSize(17);
        sendBtn.setTextColor(Color.parseColor("#17102E"));
        sendBtn.setBackground(Ui.pillBg(Color.WHITE, this));
        LinearLayout.LayoutParams sendLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sendBtn.setLayoutParams(sendLp);
        sendBtn.setOnClickListener(v -> startBroadcast());
        root.addView(sendBtn);

        nextBtn = Ui.primary(this, "Lanjut ke target berikutnya");
        nextBtn.setVisibility(View.GONE);
        nextBtn.setOnClickListener(v -> {
            CountDownLatch l = resumeLatch;
            if (l != null) l.countDown();
        });
        root.addView(nextBtn);

        Button wake = Ui.ghost(this, "Wake All");
        wake.setOnClickListener(v -> wakeAll());
        root.addView(wake);

        root.addView(Ui.dim(this, "Pesan dikirim native ke akun host ini; akun clone lain dibuka satu-satu (relay tempel manual)."));
        return root;
    }

    private Button quickChip(String label, String template) {
        Button b = Ui.ghost(this, label);
        b.setTextSize(13);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(0, 0, Ui.dp(this, 6), 0);
        b.setLayoutParams(lp);
        b.setOnClickListener(v -> msgField.setText(template));
        return b;
    }

    @Override
    protected void onResume() {
        super.onResume();
        rebuildTargets();
    }

    private void rebuildTargets() {
        targetList.removeAllViews();
        checks.clear();
        for (ModStore.Target t : store.targets()) {
            boolean installed = MuseLauncher.isInstalled(this, t.pkg);
            LinearLayout card = Ui.card(this);
            card.setBackground(Ui.rounded(Color.parseColor("#241D33"), 20, this));
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);

            TextView av = new TextView(this);
            av.setText(initials(t.label));
            av.setTextColor(Color.WHITE);
            av.setTextSize(16);
            av.setTypeface(av.getTypeface(), Typeface.BOLD);
            av.setGravity(Gravity.CENTER);
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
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
            mid.addView(Ui.body(this, t.label));
            TextView st = Ui.dim(this, installed ? "Ready to send" : "Belum terinstall");
            st.setTextColor(installed ? Ui.GOOD : Ui.DIM);
            mid.addView(st);
            row.addView(mid);

            CheckBox cb = new CheckBox(this);
            cb.setButtonTintList(android.content.res.ColorStateList.valueOf(Ui.ACCENT));
            cb.setEnabled(installed);
            cb.setOnCheckedChangeListener((btn, checked) -> refreshSendState());
            checks.put(t.idx, cb);
            row.addView(cb);
            card.addView(row);
            card.setOnClickListener(v -> {
                if (installed) { cb.setChecked(!cb.isChecked()); }
            });
            targetList.addView(card);
        }
        refreshSendState();
    }

    private void refreshSendState() {
        int n = 0;
        for (CheckBox cb : checks.values()) if (cb.isChecked()) n++;
        if (countView != null) countView.setText(n + " selected");
        if (sendBtn != null) {
            boolean ok = n > 0 && msgField != null && !msgField.getText().toString().trim().isEmpty()
                    && !broadcasting;
            sendBtn.setEnabled(ok);
            sendBtn.setBackground(Ui.pillBg(ok ? Color.WHITE : Color.parseColor("#5B5470"), this));
            sendBtn.setTextColor(ok ? Color.parseColor("#17102E") : Color.parseColor("#B8AED6"));
        }
    }

    private List<ModStore.Target> selectedTargets() {
        List<ModStore.Target> out = new ArrayList<>();
        for (ModStore.Target t : store.targets()) {
            CheckBox cb = checks.get(t.idx);
            if (cb != null && cb.isChecked()) out.add(t);
        }
        return out;
    }

    private void setStatus(int idx, String s) {
        statusByTarget.put(idx, s);
        main.post(this::rebuildResults);
    }

    private void rebuildResults() {
        if (resultList == null) return;
        resultList.removeAllViews();
        if (statusByTarget.isEmpty()) return;
        for (ModStore.Target t : store.targets()) {
            String s = statusByTarget.get(t.idx);
            if (s == null) continue;
            TextView line = Ui.dim(this, "• " + t.label + ": " + s);
            line.setPadding(0, Ui.dp(this, 2), 0, Ui.dp(this, 2));
            resultList.addView(line);
        }
    }

    private void startBroadcast() {
        String msg = msgField.getText().toString().trim();
        List<ModStore.Target> targets = selectedTargets();
        if (msg.isEmpty() || targets.isEmpty() || broadcasting) return;
        broadcasting = true;
        refreshSendState();
        statusByTarget.clear();
        rebuildResults();
        Thread th = new Thread(() -> {
            int okCount = 0;
            try {
                for (ModStore.Target t : targets) {
                    setStatus(t.idx, "Mengirim…");
                    if (getPackageName().equals(t.pkg)) {
                        HatchBridge.Result res = HatchBridge.sendAndWait(
                                getApplicationContext(), msg,
                                "Pesan broadcast dari pilot ke semua akun. Balas singkat dan jelas.",
                                120_000L, () -> !broadcasting);
                        if (res.error == null) {
                            okCount++;
                            String snippet = res.reply == null ? "" : res.reply.trim();
                            if (snippet.length() > 140) snippet = snippet.substring(0, 140) + "…";
                            setStatus(t.idx, "Balasan native: " + snippet);
                        } else {
                            setStatus(t.idx, "Gagal native: " + res.error);
                        }
                    } else {
                        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("broadcast", msg));
                        String err = MuseLauncher.openMuse(BroadcastActivity.this, t.pkg);
                        if (err != null) {
                            setStatus(t.idx, "Tidak bisa dibuka: " + err);
                            continue;
                        }
                        okCount++;
                        setStatus(t.idx, "Dibuka (relay) — tempel & kirim di Muse ini, lalu tap Lanjut.");
                        resumeLatch = new CountDownLatch(1);
                        main.post(() -> nextBtn.setVisibility(View.VISIBLE));
                        try {
                            resumeLatch.await();
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            break;
                        }
                        main.post(() -> nextBtn.setVisibility(View.GONE));
                        setStatus(t.idx, "Relay selesai (manual)");
                    }
                }
            } finally {
                broadcasting = false;
                final int ok = okCount;
                final int total = targets.size();
                main.post(() -> {
                    refreshSendState();
                    Toast.makeText(BroadcastActivity.this,
                            "Broadcast selesai: " + ok + "/" + total + " terkirim", Toast.LENGTH_LONG).show();
                });
            }
        }, "broadcast-loop");
        th.start();
    }

    private void wakeAll() {
        List<ModStore.Target> targets = selectedTargets();
        if (targets.isEmpty()) {
            for (ModStore.Target t : store.targets()) {
                if (MuseLauncher.isInstalled(this, t.pkg)) targets.add(t);
            }
        }
        if (targets.isEmpty()) { toast("Tidak ada target terinstall"); return; }
        final List<ModStore.Target> queue = new ArrayList<>(targets);
        Runnable[] step = new Runnable[1];
        step[0] = () -> {
            if (queue.isEmpty()) return;
            ModStore.Target t = queue.remove(0);
            String err = MuseLauncher.openMuse(BroadcastActivity.this, t.pkg);
            setStatus(t.idx, err == null ? "Terbangun" : err);
            if (!queue.isEmpty()) main.postDelayed(step[0], 1800);
        };
        step[0].run();
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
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

    @Override
    protected void onDestroy() {
        broadcasting = false;
        CountDownLatch l = resumeLatch;
        if (l != null) l.countDown();
        if (store != null) store.closeQuietly();
        super.onDestroy();
    }
}
