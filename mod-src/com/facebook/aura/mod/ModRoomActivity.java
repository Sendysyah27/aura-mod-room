package com.facebook.aura.mod;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.Set;

/**
 * Group-chat room (Muse Talk style) inside native Muse:
 * floating pill header with stacked agent avatars, pinned pilot order,
 * bubbles with division badges, composer pill at the bottom.
 * Engines: native Hatch in-process (default) or clipboard relay.
 */
public class ModRoomActivity extends Activity {

    public static final String EXTRA_ROOM_ID = "room_id";
    public static final String EXTRA_OPEN_NATIVE = "open_native";

    private static final int[] AGENT_COLORS = {
            Color.parseColor("#F472B6"), Color.parseColor("#38BDF8"),
            Color.parseColor("#A78BFA"), Color.parseColor("#34D399"),
            Color.parseColor("#FBBF24"), Color.parseColor("#F87171"),
            Color.parseColor("#22D3EE"), Color.parseColor("#FB923C"),
    };

    private ModStore store;
    private long roomId;
    private SharedPreferences prefs;
    private boolean engineNative = true;

    private TextView titleView;
    private TextView statusView;
    private TextView pinnedView;
    private TextView memberCountView;
    private LinearLayout stackBox;
    private LinearLayout messagesBox;
    private ScrollView messagesScroll;
    private LinearLayout actionBar;
    private LinearLayout controlsBar;
    private EditText composerField;
    private EditText relayReplyField;

    private ModStore.Room room;
    private List<ModStore.Agent> members = new ArrayList<>();
    private ModStore.Agent moderator;
    private String currentPrompt = "";
    private final Map<Long, Integer> colorByAgent = new HashMap<>();

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private volatile boolean nativeRunning = false;
    private volatile boolean nativePaused = false;
    private volatile boolean nativeStopped = false;
    private volatile boolean nativeSending = false;
    private final Set<String> ownRequestIds = Collections.synchronizedSet(new HashSet<>());
    private volatile long lastPilotSeq = -1;

    private static final int REQ_WORKER = 77;
    private final BroadcastReceiver workerReceiver = new WorkerReceiver();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new ModStore(this);
        prefs = getSharedPreferences("aura_mod_prefs", MODE_PRIVATE);
        engineNative = !"relay".equals(prefs.getString("engine", "native"));
        roomId = getIntent().getLongExtra(EXTRA_ROOM_ID, 0);
        reload();
        if (room == null) { finish(); return; }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(Ui.gradientBg());

        root.addView(buildPillHeader());
        root.addView(buildPinnedBar());

        messagesBox = new LinearLayout(this);
        messagesBox.setOrientation(LinearLayout.VERTICAL);
        int mp = Ui.dp(this, 12);
        messagesBox.setPadding(mp, mp, mp, mp);
        messagesScroll = new ScrollView(this);
        messagesScroll.setFillViewport(true);
        messagesScroll.addView(messagesBox);
        messagesScroll.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        root.addView(messagesScroll);

        actionBar = new LinearLayout(this);
        actionBar.setOrientation(LinearLayout.VERTICAL);
        actionBar.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));
        root.addView(actionBar);

        controlsBar = new LinearLayout(this);
        controlsBar.setOrientation(LinearLayout.HORIZONTAL);
        controlsBar.setPadding(Ui.dp(this, 12), Ui.dp(this, 4), Ui.dp(this, 12), Ui.dp(this, 4));
        Button startBtn = Ui.primary(this, "▶ Mulai");
        LinearLayout.LayoutParams b1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        b1.setMargins(0, 0, Ui.dp(this, 6), 0);
        startBtn.setLayoutParams(b1);
        startBtn.setOnClickListener(v -> startNativeLoop());
        controlsBar.addView(startBtn);
        Button pauseBtn = Ui.ghost(this, "Jeda/Lanjut");
        LinearLayout.LayoutParams b2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        b2.setMargins(0, 0, Ui.dp(this, 6), 0);
        pauseBtn.setLayoutParams(b2);
        pauseBtn.setOnClickListener(v -> {
            nativePaused = !nativePaused;
            postStatus(nativePaused ? "Loop dijeda pilot." : "Loop lanjut.");
        });
        controlsBar.addView(pauseBtn);
        Button stopBtn = Ui.ghost(this, "Stop");
        stopBtn.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        stopBtn.setOnClickListener(v -> {
            nativeStopped = true;
            postStatus("Stop loop diminta pilot...");
        });
        controlsBar.addView(stopBtn);
        root.addView(controlsBar);

        root.addView(buildComposer());
        setContentView(root);
        try {
            IntentFilter wf = new IntentFilter(WorkerActivity.ACTION_RESULT);
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(workerReceiver, wf, Context.RECEIVER_EXPORTED);
            } else {
                registerReceiver(workerReceiver, wf);
            }
        } catch (Throwable ignored) { }
        refresh();
        if (getIntent().getBooleanExtra(EXTRA_OPEN_NATIVE, false) && engineNative) {
            mainHandler.postDelayed(this::startNativeLoop, 700);
        }
    }

    private View buildPillHeader() {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setPadding(Ui.dp(this, 10), Ui.dp(this, 10), Ui.dp(this, 10), Ui.dp(this, 4));

        LinearLayout pill = new LinearLayout(this);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setBackground(Ui.pillBg(Color.parseColor("#2E2450"), this));
        int pp = Ui.dp(this, 10);
        pill.setPadding(pp, Ui.dp(this, 8), pp, Ui.dp(this, 8));
        LinearLayout.LayoutParams pillLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pill.setLayoutParams(pillLp);

        TextView back = new TextView(this);
        back.setText("‹");
        back.setTextColor(Ui.TEXT);
        back.setTextSize(24);
        back.setGravity(Gravity.CENTER);
        int bd = Ui.dp(this, 36);
        back.setLayoutParams(new LinearLayout.LayoutParams(bd, bd));
        back.setOnClickListener(v -> finish());
        pill.addView(back);

        stackBox = new LinearLayout(this);
        stackBox.setGravity(Gravity.CENTER_VERTICAL);
        stackBox.setOnClickListener(v -> showMembersDialog());
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stLp.setMargins(Ui.dp(this, 4), 0, Ui.dp(this, 10), 0);
        stackBox.setLayoutParams(stLp);
        pill.addView(stackBox);

        LinearLayout center = new LinearLayout(this);
        center.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        center.setLayoutParams(cLp);

        memberCountView = new TextView(this);
        memberCountView.setTextColor(Ui.TEXT);
        memberCountView.setTextSize(13);
        center.addView(memberCountView);

        titleView = new TextView(this);
        titleView.setTextColor(Ui.DIM);
        titleView.setTextSize(11);
        titleView.setMaxLines(1);
        titleView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        center.addView(titleView);

        statusView = new TextView(this);
        statusView.setTextColor(Ui.DIM);
        statusView.setTextSize(11);
        statusView.setMaxLines(1);
        statusView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        center.addView(statusView);
        pill.addView(center);

        TextView menu = new TextView(this);
        menu.setText("⋮");
        menu.setTextColor(Ui.TEXT);
        menu.setTextSize(22);
        menu.setGravity(Gravity.CENTER);
        menu.setLayoutParams(new LinearLayout.LayoutParams(bd, bd));
        menu.setOnClickListener(v -> showMenuDialog());
        pill.addView(menu);

        wrap.addView(pill);
        return wrap;
    }

    private View buildPinnedBar() {
        LinearLayout pinned = new LinearLayout(this);
        pinned.setOrientation(LinearLayout.HORIZONTAL);
        pinned.setGravity(Gravity.CENTER_VERTICAL);
        pinned.setBackground(Ui.rounded(Color.parseColor("#241D33"), 16, this));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(Ui.dp(this, 12), Ui.dp(this, 4), Ui.dp(this, 12), Ui.dp(this, 4));
        pinned.setLayoutParams(lp);
        int pp = Ui.dp(this, 10);
        pinned.setPadding(pp, Ui.dp(this, 7), pp, Ui.dp(this, 7));

        TextView icon = Ui.body(this, "📌");
        pinned.addView(icon);
        pinnedView = Ui.body(this, "");
        pinnedView.setTextSize(13);
        LinearLayout.LayoutParams pvLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        pvLp.setMargins(Ui.dp(this, 8), 0, Ui.dp(this, 8), 0);
        pinnedView.setLayoutParams(pvLp);
        pinnedView.setMaxLines(2);
        pinnedView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        pinned.addView(pinnedView);
        TextView edit = Ui.body(this, "Ubah");
        edit.setTextColor(Ui.ACCENT);
        edit.setTextSize(13);
        pinned.addView(edit);
        pinned.setOnClickListener(v -> editMainTaskDialog());
        return pinned;
    }

    private View buildComposer() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackground(Ui.pillBg(Color.parseColor("#241D33"), this));
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        barLp.setMargins(Ui.dp(this, 12), Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 12));
        bar.setLayoutParams(barLp);
        int pp = Ui.dp(this, 8);
        bar.setPadding(pp, pp, pp, pp);

        TextView attach = new TextView(this);
        attach.setText("📎");
        attach.setTextSize(18);
        attach.setGravity(Gravity.CENTER);
        int ad = Ui.dp(this, 40);
        attach.setLayoutParams(new LinearLayout.LayoutParams(ad, ad));
        attach.setOnClickListener(v -> toast("Lampiran belum didukung di room native — pilot kirim teks dulu."));
        bar.addView(attach);

        composerField = new EditText(this);
        composerField.setHint("Tulis sebagai Pilot");
        composerField.setHintTextColor(Ui.DIM);
        composerField.setTextColor(Ui.TEXT);
        composerField.setBackground(null);
        composerField.setTextSize(15);
        LinearLayout.LayoutParams fLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        composerField.setLayoutParams(fLp);
        bar.addView(composerField);

        Button send = new Button(this);
        send.setText("➤");
        send.setTextColor(Color.WHITE);
        send.setTextSize(16);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(Ui.ACCENT);
        send.setBackground(g);
        int sd = Ui.dp(this, 44);
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(sd, sd);
        sLp.setMargins(Ui.dp(this, 6), 0, 0, 0);
        send.setLayoutParams(sLp);
        send.setOnClickListener(v -> injectPilot());
        bar.addView(send);
        return bar;
    }

    private void showMenuDialog() {
        String[] items = {
                "Mesin: " + (engineNative ? "Native Hatch" : "Relay") + " (ketuk ganti)",
                "Mode: " + room.mode + " (ketuk ganti)",
                "Simpulkan dengan moderator",
                "Export transkrip .txt",
                "Selesai tanpa simpulan",
        };
        new AlertDialog.Builder(this)
                .setTitle(room.title)
                .setItems(items, (d, w) -> {
                    switch (w) {
                        case 0:
                            engineNative = !engineNative;
                            prefs.edit().putString("engine", engineNative ? "native" : "relay").apply();
                            if (!engineNative) nativeStopped = true;
                            refresh();
                            break;
                        case 1:
                            room.mode = "pilot".equals(room.mode) ? "auto" : "pilot";
                            store.saveRoom(room);
                            refresh();
                            break;
                        case 2:
                            if (moderator == null) { toast("Room ini tidak punya moderator"); return; }
                            room.status = "mod";
                            room.turnApproved = 0;
                            store.saveRoom(room);
                            refresh();
                            break;
                        case 3:
                            exportTranscript();
                            break;
                        case 4:
                            room.status = "done";
                            store.saveRoom(room);
                            store.addMessage(roomId, "PILOT", "system", "Pilot menutup room.");
                            refresh();
                            break;
                        default:
                            break;
                    }
                })
                .show();
    }

    private void showMembersDialog() {
        List<ModStore.Agent> all = new ArrayList<>(members);
        if (moderator != null && !all.contains(moderator)) all.add(moderator);
        if (all.isEmpty()) { toast("Belum ada agent anggota"); return; }
        String[] names = new String[all.size()];
        for (int i = 0; i < all.size(); i++) {
            names[i] = all.get(i).name + "  •  Division " + all.get(i).targetIdx
                    + "  —  " + all.get(i).task;
        }
        new AlertDialog.Builder(this)
                .setTitle("Anggota — tap = suruh bicara")
                .setItems(names, (d, w) -> {
                    ModStore.Agent a = all.get(w);
                    room.forcedId = a.id;
                    room.nextIdx = indexOf(a);
                    room.turnApproved = 1;
                    if ("mod".equals(room.status)) room.status = "live";
                    store.saveRoom(room);
                    refresh();
                    toast(a.name + " bicara berikutnya");
                })
                .show();
    }

    // ---------- data / state ----------

    private void reload() {
        room = store.room(roomId);
        if (room == null) return;
        members = store.members(roomId);
        moderator = room.moderatorId > 0 ? store.agent(room.moderatorId) : null;
    }

    private ModStore.Agent currentSpeaker() {
        if (room == null || "done".equals(room.status)) return null;
        if ("mod".equals(room.status)) return moderator;
        if (room.forcedId > 0) {
            ModStore.Agent f = store.agent(room.forcedId);
            if (f != null) return f;
        }
        if (members.isEmpty()) return null;
        int i = ((room.nextIdx % members.size()) + members.size()) % members.size();
        return members.get(i);
    }

    private boolean gated() {
        return room != null && "pilot".equals(room.mode) && room.turnApproved == 0
                && !"done".equals(room.status);
    }

    private void advance(ModStore.Agent speaker, String replyBody) {
        room.turnApproved = 0;
        room.forcedId = 0;
        if ("mod".equals(room.status)) {
            room.status = "done";
            return;
        }
        if (replyBody != null && replyBody.toLowerCase().contains("@pilot")) {
            room.awaitingPilot = 1;
        }
        ModStore.Agent mentioned = firstMentioned(replyBody, speaker);
        if (mentioned != null) room.nextIdx = indexOf(mentioned);
        else room.nextIdx = indexOf(speaker) + 1;
        if (!members.isEmpty() && room.nextIdx >= members.size()) {
            room.nextIdx = 0;
            room.curRound++;
        }
        if (room.curRound > room.maxRounds) {
            if (moderator != null) {
                room.status = "mod";
            } else {
                room.status = "done";
                store.addMessage(roomId, "SISTEM", "system",
                        "Ronde habis (" + room.maxRounds + ") — room selesai tanpa moderator. Export transkrip di bawah.");
            }
        } else {
            room.status = "live";
        }
    }

    private int indexOf(ModStore.Agent a) {
        if (a == null) return 0;
        for (int i = 0; i < members.size(); i++) if (members.get(i).id == a.id) return i;
        return 0;
    }

    private ModStore.Agent firstMentioned(String body, ModStore.Agent except) {
        if (body == null) return null;
        String low = body.toLowerCase();
        ModStore.Agent best = null;
        int bestPos = Integer.MAX_VALUE;
        for (ModStore.Agent a : members) {
            if (except != null && a.id == except.id) continue;
            int p = low.indexOf("@" + a.name.toLowerCase());
            if (p >= 0 && p < bestPos) { bestPos = p; best = a; }
        }
        return best;
    }

    private int colorFor(ModStore.Agent a) {
        Integer c = colorByAgent.get(a.id);
        if (c == null) {
            int idx = members.indexOf(a);
            if (idx < 0) idx = colorByAgent.size();
            c = AGENT_COLORS[Math.abs(idx) % AGENT_COLORS.length];
            if (moderator != null && a.id == moderator.id) c = Color.parseColor("#EAB308");
            colorByAgent.put(a.id, c);
        }
        return c;
    }

    // ---------- pilot actions ----------

    private void editMainTaskDialog() {
        EditText et = Ui.field(this, "Perintah utama room (untuk semua agent)", true);
        et.setText(room.mainTask);
        new AlertDialog.Builder(this)
                .setTitle("📌 Perintah Utama")
                .setView(et)
                .setPositiveButton("Terapkan", (d, w) -> applyMainTask(et.getText().toString().trim()))
                .setNegativeButton("Batal", null)
                .show();
    }

    private void applyMainTask(String t) {
        if (t == null || t.isEmpty()) { toast("Perintah utama kosong"); return; }
        room.mainTask = t;
        room.awaitingPilot = 0;
        nativePaused = false;
        store.saveRoom(room);
        store.addMessage(roomId, "PILOT", "pilot", "PERINTAH UTAMA BARU: " + t);
        refresh();
        toast("Perintah utama diterapkan");
    }

    private void injectPilot() {
        String t = composerField.getText().toString().trim();
        if (t.isEmpty()) return;
        composerField.setText("");
        room.awaitingPilot = 0;
        nativePaused = false;
        if (!"done".equals(room.status) && !"draft".equals(room.status)) room.status = "live";
        store.saveRoom(room);
        store.addMessage(roomId, "PILOT", "pilot", t);
        refresh();
    }

    private void copyAndOpen() {
        ModStore.Agent speaker = currentSpeaker();
        if (speaker == null) { toast("Tidak ada giliran aktif"); return; }
        if (gated()) { toast("Setujui giliran dulu (mode Pilot)"); return; }
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("prompt-" + speaker.name, currentPrompt));
        if ("draft".equals(room.status)) room.status = "live";
        store.saveRoom(room);
        ModStore.Target t = store.target(speaker.targetIdx);
        String pkg = t == null ? "" : t.pkg;
        String err = MuseLauncher.openMuse(this, pkg);
        toast(err == null
                ? "Prompt tersalin. Tempel & kirim di Muse " + speaker.name
                + ", salin balasannya, balik ke room."
                : "Prompt tersalin, tapi Muse target tidak terbuka: " + err);
    }

    private void saveReply() {
        ModStore.Agent speaker = currentSpeaker();
        if (speaker == null) { toast("Room sudah selesai"); return; }
        String reply = relayReplyField == null ? "" : relayReplyField.getText().toString().trim();
        if (reply.isEmpty()) { toast("Tempel reply agent dulu"); return; }
        boolean concluding = "mod".equals(room.status);
        store.addMessage(roomId, speaker.name, concluding ? "moderator" : "agent", reply);
        relayReplyField.setText("");
        advance(speaker, reply);
        store.saveRoom(room);
        refresh();
        if ("done".equals(room.status)) toast("Room selesai. Export transkrip bila perlu.");
    }

    private void skipTurn() {
        ModStore.Agent speaker = currentSpeaker();
        if (speaker == null) return;
        store.addMessage(roomId, "PILOT", "system", "Pilot skip giliran " + speaker.name + ".");
        if ("mod".equals(room.status)) room.status = "done";
        else advance(speaker, null);
        store.saveRoom(room);
        refresh();
    }

    // ---------- prompt ----------

    private String buildPrompt(ModStore.Agent speaker, boolean concluding) {
        if (concluding) {
            return "Anda adalah " + speaker.name + ", moderator room diskusi dengan tugas tetap: " + speaker.task + "\n"
                    + "Tugas utama room: " + room.mainTask + "\n\n"
                    + "Transkrip penuh:\n" + transcriptTail(12000) + "\n\n"
                    + "Tulis simpulan akhir diskusi: hasil utama, keputusan/kesepakatan, dan langkah berikutnya. "
                    + "Ringkas dan jelas (maksimal ~4 paragraf).";
        }
        return "Anda adalah " + speaker.name + ", anggota room diskusi dengan tugas tetap: " + speaker.task + "\n"
                + "Tugas utama room (perintah pilot): " + room.mainTask + "\n\n"
                + "Transkrip diskusi sejauh ini:\n" + transcriptTail(6000) + "\n\n"
                + "Berikan kontribusi berikutnya sekarang, fokus pada tugas Anda dan tugas utama room. "
                + "Balas singkat dan jelas (maksimal ~3 paragraf). Jangan mengulang pesan orang lain. "
                + "Anda boleh menulis @NamaAgentLain untuk menyerahkan giliran, atau @pilot jika butuh keputusan pilot. "
                + "Balasan Anda akan diteruskan pilot ke agent berikutnya apa adanya.";
    }

    private String transcriptTail(int maxChars) {
        List<ModStore.Msg> msgs = store.messages(roomId);
        StringBuilder sb = new StringBuilder();
        int from = Math.max(0, msgs.size() - 16);
        for (int i = from; i < msgs.size(); i++) {
            sb.append("[").append("pilot".equals(msgs.get(i).kind) ? "PILOT" : msgs.get(i).speaker)
                    .append("] ").append(msgs.get(i).body).append("\n");
        }
        String s = sb.toString();
        if (s.length() > maxChars) s = s.substring(s.length() - maxChars);
        return s.isEmpty() ? "(belum ada pesan)" : s;
    }

    // ---------- native Hatch loop ----------

    private void startNativeLoop() {
        if (!engineNative) { toast("Aktifkan Mesin Native Hatch dulu (menu ⋮)"); return; }
        reload();
        if (room == null || "done".equals(room.status)) { toast("Room sudah selesai"); return; }
        nativeStopped = false;
        if (nativeRunning) {
            nativePaused = false;
            postStatus("Loop lanjut.");
            return;
        }
        nativePaused = false;
        Thread t = new Thread(this::nativeLoop, "native-room-loop");
        t.start();
        postStatus("Loop dimulai (mode " + room.mode + ")...");
        // The room lives in Muse's own chat: jump straight there.
        String err = MuseLauncher.openMuse(this, getPackageName());
        if (err != null) toast("Loop jalan, tapi gagal buka Muse: " + err);
    }

    /**
     * Scans the native Muse session for pilot-typed messages.
     * Returns 0 none, 1 approve/inject, 2 pilot typed SKIP.
     * Pilot messages are recorded into the room transcript.
     */
    private int scanPilots() {
        int result = 0;
        try {
            List<HatchBridge.PilotMsg> fresh = HatchBridge.scanPilotMessages(
                    getApplicationContext(), ownRequestIds, lastPilotSeq);
            for (HatchBridge.PilotMsg pm : fresh) {
                if (pm.seq > lastPilotSeq) lastPilotSeq = pm.seq;
                reload();
                if (room == null) break;
                store.addMessage(roomId, "PILOT", "pilot", pm.text);
                room.awaitingPilot = 0;
                room.turnApproved = 1;
                store.saveRoom(room);
                result = pm.text.trim().equalsIgnoreCase("SKIP") ? 2 : 1;
            }
            if (!fresh.isEmpty()) mainHandler.post(this::refresh);
        } catch (Throwable ignored) { }
        return result;
    }

    private void nativeLoop() {
        nativeRunning = true;
        nativeSending = false;
        ownRequestIds.clear();
        lastPilotSeq = HatchBridge.maxUserSeq(getApplicationContext());
        try {
            while (!nativeStopped) {
                reload();
                if (room == null || "done".equals(room.status)) break;
                ModStore.Agent speaker = currentSpeaker();
                if (speaker == null) break;
                boolean concluding = "mod".equals(room.status);

                int scan0 = scanPilots();
                if (scan0 == 2) {
                    reload();
                    ModStore.Agent cur = currentSpeaker();
                    if (cur != null && !"done".equals(room.status)) {
                        store.addMessage(roomId, "PILOT", "system",
                                "Pilot skip giliran " + cur.name + " (via chat Muse).");
                        if ("mod".equals(room.status)) room.status = "done";
                        else advance(cur, null);
                        store.saveRoom(room);
                    }
                    mainHandler.post(this::refresh);
                    continue;
                }
                reload();
                speaker = currentSpeaker();
                if (speaker == null) break;
                concluding = "mod".equals(room.status);

                if ("pilot".equals(room.mode) && room.turnApproved == 0) {
                    postStatus("Menunggu aba-aba untuk " + speaker.name
                            + " — ketik di chat Muse ini untuk setuju, atau ketik SKIP.");
                    boolean gateSkipped = false;
                    while (!nativeStopped) {
                        reload();
                        if (room == null || "done".equals(room.status) || room.turnApproved == 1) break;
                        int sc = scanPilots();
                        if (sc == 2) { gateSkipped = true; break; }
                        if (sc == 1) break;
                        sleepPoll();
                    }
                    if (nativeStopped) break;
                    if (gateSkipped) {
                        reload();
                        ModStore.Agent cur = currentSpeaker();
                        if (cur != null && !"done".equals(room.status)) {
                            store.addMessage(roomId, "PILOT", "system",
                                    "Pilot skip giliran " + cur.name + " (via chat Muse).");
                            if ("mod".equals(room.status)) room.status = "done";
                            else advance(cur, null);
                            store.saveRoom(room);
                        }
                        mainHandler.post(this::refresh);
                        continue;
                    }
                    reload();
                    if (room == null || "done".equals(room.status)) break;
                    speaker = currentSpeaker();
                    if (speaker == null) break;
                    concluding = "mod".equals(room.status);
                }

                while (nativePaused && !nativeStopped) {
                    if (scanPilots() >= 1) nativePaused = false;
                    sleepPoll();
                }
                if (nativeStopped) break;

                String hidden;
                String text;
                if (concluding) {
                    hidden = "Anda " + speaker.name + ", moderator room diskusi. Tugas tetapmu: " + speaker.task
                            + ". Tugas utama room: " + room.mainTask
                            + ".\n\nTranskrip penuh room:\n" + transcriptTail(12000)
                            + "\n\nTulis simpulan akhir diskusi: hasil utama, keputusan/kesepakatan, dan langkah berikutnya. Ringkas dan jelas (maks ~4 paragraf).";
                    text = "@" + speaker.name + " — simpulan akhir room sekarang, ya.";
                } else {
                    hidden = "Anda adalah " + speaker.name + ", anggota room diskusi multi-agent. Tugas tetapmu: " + speaker.task
                            + ". Tugas utama room (perintah pilot): " + room.mainTask
                            + ".\n\nTranskrip room sejauh ini:\n" + transcriptTail(6000)
                            + "\n\nBalasanmu akan diteruskan ke agent berikutnya. Boleh @mention nama agent lain untuk menyerahkan giliran, atau @pilot bila butuh keputusan pilot.";
                    text = "@" + speaker.name + " — giliranmu. Tugas utama: " + room.mainTask
                            + ". Berikan kontribusi berikutnya sesuai tugasmu: " + speaker.task;
                }

                postStatus((concluding ? "Moderator " : "") + speaker.name + " sedang mengetik…");
                nativeSending = true;
                mainHandler.post(this::refresh);
                HatchBridge.Result res = sendTurn(speaker, text, hidden);
                nativeSending = false;
                if (res.requestId != null) ownRequestIds.add(res.requestId);
                if (nativeStopped) break;

                if (res.error != null) {
                    reload();
                    store.addMessage(roomId, "SISTEM", "system",
                            "Native gagal untuk " + speaker.name + ": " + res.error);
                    nativePaused = true;
                    postStatus("Error pada " + speaker.name + ". Perbaiki lalu tap ▶ Mulai untuk retry.");
                    mainHandler.post(this::refresh);
                    while (nativePaused && !nativeStopped) {
                        if (scanPilots() >= 1) nativePaused = false;
                        sleepPoll();
                    }
                    continue;
                }

                String reply = res.reply == null ? "" : res.reply.trim();
                reload();
                ModStore.Agent spk = speaker;
                if (res.autoApproved > 0) {
                    store.addMessage(roomId, "SISTEM", "system",
                            "Auto-approve room: " + res.autoApproved + " permission agent disetujui otomatis.");
                }
                store.addMessage(roomId, spk.name, concluding ? "moderator" : "agent", reply);
                advance(spk, reply);
                store.saveRoom(room);
                if (room.awaitingPilot == 1) {
                    nativePaused = true;
                    postStatus(spk.name + " memanggil @pilot — tulis arahanmu di composer.");
                } else {
                    postStatus(spk.name + " selesai bicara.");
                }
                mainHandler.post(this::refresh);
            }
        } finally {
            nativeRunning = false;
            nativeSending = false;
            mainHandler.post(this::refresh);
        }
    }

    /** Routes one turn: direct bridge for this host clone, WorkerActivity for other clones. */
    private HatchBridge.Result sendTurn(ModStore.Agent agent, String text, String hidden) {
        ModStore.Target tgt = store.target(agent.targetIdx);
        String pkg = tgt == null ? "" : tgt.pkg;
        if (pkg.isEmpty() || pkg.equals(getPackageName())) {
            return HatchBridge.sendAndWait(
                    getApplicationContext(), text, hidden, 180_000L, () -> nativeStopped, true);
        }
        HatchBridge.Result out = new HatchBridge.Result();
        WorkerReceiver.expectedToken = UUID.randomUUID().toString();
        WorkerReceiver.reply = null;
        WorkerReceiver.error = null;
        WorkerReceiver.autoApproved = 0;
        WorkerReceiver.latch = new CountDownLatch(1);
        Intent i = new Intent();
        i.setComponent(new ComponentName(pkg, "com.facebook.aura.mod.WorkerActivity"));
        i.putExtra(WorkerActivity.EXTRA_TEXT, text);
        i.putExtra(WorkerActivity.EXTRA_HIDDEN, hidden);
        i.putExtra(WorkerActivity.EXTRA_AGENT, agent.name);
        i.putExtra(WorkerActivity.EXTRA_HOST_PKG, getPackageName());
        i.putExtra(WorkerActivity.EXTRA_TOKEN, WorkerReceiver.expectedToken);
        try {
            startActivityForResult(i, REQ_WORKER);
        } catch (Exception e) {
            out.error = "WorkerActivity tidak bisa dibuka di " + pkg + " (" + e.getMessage()
                    + ") — install varian mod terbaru di target itu, atau pakai Relay.";
            return out;
        }
        try {
            if (!WorkerReceiver.latch.await(185, TimeUnit.SECONDS)) {
                out.error = "Worker di " + pkg + " timeout (185 detik)";
                return out;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            out.error = "terinterupsi";
            return out;
        }
        out.reply = WorkerReceiver.reply;
        out.error = WorkerReceiver.error;
        out.autoApproved = WorkerReceiver.autoApproved;
        return out;
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_WORKER) return;
        if (resultCode == RESULT_OK && data != null) {
            WorkerReceiver.reply = data.getStringExtra(WorkerActivity.EXTRA_REPLY);
            WorkerReceiver.autoApproved = data.getIntExtra(WorkerActivity.EXTRA_AUTO, 0);
        } else {
            WorkerReceiver.error = data != null ? data.getStringExtra(WorkerActivity.EXTRA_ERROR) : null;
            if (WorkerReceiver.error == null) WorkerReceiver.error = "worker gagal tanpa pesan";
        }
        CountDownLatch l = WorkerReceiver.latch;
        if (l != null) l.countDown();
    }

    private void sleepPoll() {
        try { Thread.sleep(300); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    private void postStatus(String s) {
        mainHandler.post(() -> { if (statusView != null) statusView.setText(s); });
    }

    // ---------- UI refresh ----------

    private void refresh() {
        reload();
        if (room == null) return;
        titleView.setText("Chat Rooms  •  " + room.title);
        memberCountView.setText("👥 " + (members.size() + 1));
        String st = room.status + " • " + room.mode + " • ronde "
                + Math.min(Math.max(1, room.curRound), room.maxRounds) + "/" + room.maxRounds
                + (engineNative ? " • Native" : " • Relay");
        if (room.awaitingPilot == 1) st = "⚠ " + st + " — ada yang manggil @pilot";
        statusView.setText(st);
        statusView.setTextColor(room.awaitingPilot == 1 ? Ui.WARN : Ui.DIM);

        pinnedView.setText(room.mainTask == null || room.mainTask.isEmpty()
                ? "(perintah utama kosong — tap untuk isi)" : room.mainTask);
        pinnedView.setTextColor(room.awaitingPilot == 1 ? Ui.WARN : Ui.TEXT);

        rebuildStack();
        rebuildActionBar();
        controlsBar.setVisibility(engineNative ? View.VISIBLE : View.GONE);
        refreshTranscript();
    }

    private void rebuildStack() {
        stackBox.removeAllViews();
        List<ModStore.Agent> all = new ArrayList<>(members);
        if (moderator != null && indexOf(moderator) < 0) all.add(moderator);
        int shown = 0;
        for (ModStore.Agent a : all) {
            if (shown >= 4) break;
            TextView av = new TextView(this);
            av.setText(initials(a.name));
            av.setTextColor(Color.WHITE);
            av.setTextSize(12);
            av.setTypeface(av.getTypeface(), Typeface.BOLD);
            av.setGravity(Gravity.CENTER);
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(colorFor(a));
            av.setBackground(g);
            int ad = Ui.dp(this, 34);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ad, ad);
            if (shown > 0) lp.setMargins(-Ui.dp(this, 12), 0, 0, 0);
            av.setLayoutParams(lp);
            stackBox.addView(av);
            shown++;
        }
        if (all.size() > 4) {
            TextView more = Ui.dim(this, " +" + (all.size() - 4));
            stackBox.addView(more);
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

    private void rebuildActionBar() {
        actionBar.removeAllViews();
        actionBar.setVisibility(View.GONE);
        if (room == null) return;
        boolean done = "done".equals(room.status);
        ModStore.Agent speaker = currentSpeaker();

        if (done) {
            TextView t = Ui.dim(this, "✅ Diskusi selesai — export transkrip lewat menu ⋮.");
            actionBar.addView(t);
            actionBar.setVisibility(View.VISIBLE);
            return;
        }
        if (speaker == null) return;

        if (gated()) {
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            TextView label = Ui.body(this, "Giliran " + speaker.name + " menunggu kamu");
            label.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(label);
            Button approve = Ui.primary(this, "Setujui");
            approve.setOnClickListener(v -> {
                room.turnApproved = 1;
                store.saveRoom(room);
                refresh();
            });
            row.addView(approve);
            Button skip = Ui.ghost(this, "Skip");
            LinearLayout.LayoutParams skLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            skLp.setMargins(Ui.dp(this, 8), 0, 0, 0);
            skip.setLayoutParams(skLp);
            skip.setOnClickListener(v -> skipTurn());
            row.addView(skip);
            actionBar.addView(row);
            actionBar.setVisibility(View.VISIBLE);
        } else if (!engineNative) {
            currentPrompt = buildPrompt(speaker, "mod".equals(room.status));
            TextView preview = Ui.dim(this, "Prompt untuk " + speaker.name + ":\n" + currentPrompt);
            preview.setMaxLines(4);
            preview.setEllipsize(android.text.TextUtils.TruncateAt.END);
            actionBar.addView(preview);
            Button copyBtn = Ui.primary(this, "Salin Prompt & Buka Muse " + speaker.name);
            copyBtn.setOnClickListener(v -> copyAndOpen());
            actionBar.addView(copyBtn);
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            relayReplyField = Ui.field(this, "Tempel reply " + speaker.name + " dari Muse...", false);
            relayReplyField.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(relayReplyField);
            Button saveBtn = Ui.primary(this, "Simpan");
            LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            sbLp.setMargins(Ui.dp(this, 8), 0, 0, 0);
            saveBtn.setLayoutParams(sbLp);
            saveBtn.setOnClickListener(v -> saveReply());
            row.addView(saveBtn);
            actionBar.addView(row);
            actionBar.setVisibility(View.VISIBLE);
        } else {
            TextView t = Ui.dim(this, nativeRunning
                    ? (nativeSending ? speaker.name + " sedang mengetik…" : "Loop jalan — giliran " + speaker.name)
                    : "Siap. Tap ▶ Mulai untuk giliran " + speaker.name + ".");
            actionBar.addView(t);
            actionBar.setVisibility(View.VISIBLE);
            currentPrompt = buildPrompt(speaker, "mod".equals(room.status));
        }
    }

    private void refreshTranscript() {
        messagesBox.removeAllViews();
        List<ModStore.Msg> msgs = store.messages(roomId);
        SimpleDateFormat fmt = new SimpleDateFormat("HH:mm", Locale.getDefault());
        if (msgs.isEmpty()) {
            TextView empty = Ui.dim(this, "Belum ada pesan. Pilot kirim pesan pertama di bawah, atau tap ▶ Mulai.");
            empty.setGravity(Gravity.CENTER);
            messagesBox.addView(empty);
        }
        for (ModStore.Msg m : msgs) {
            if ("system".equals(m.kind)) {
                messagesBox.addView(systemPill(m.body));
            } else if ("pilot".equals(m.kind)) {
                messagesBox.addView(pilotBubble(m, fmt));
            } else {
                messagesBox.addView(agentBubble(m, fmt));
            }
        }
        if (nativeSending) {
            ModStore.Agent spk = currentSpeaker();
            String who = spk != null ? spk.name : "Agent";
            TextView typing = Ui.dim(this, who + " sedang mengetik …");
            typing.setPadding(Ui.dp(this, 48), Ui.dp(this, 4), 0, Ui.dp(this, 4));
            messagesBox.addView(typing);
        }
        if (messagesScroll != null) {
            messagesScroll.post(() -> messagesScroll.fullScroll(View.FOCUS_DOWN));
        }
    }

    private View systemPill(String body) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER);
        TextView pill = new TextView(this);
        pill.setText(body);
        pill.setTextColor(Ui.DIM);
        pill.setTextSize(12);
        pill.setBackground(Ui.pillBg(Color.parseColor("#241D33"), this));
        int pp = Ui.dp(this, 8);
        pill.setPadding(pp, Ui.dp(this, 4), pp, Ui.dp(this, 4));
        row.addView(pill);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rp.setMargins(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
        row.setLayoutParams(rp);
        return row;
    }

    private View pilotBubble(ModStore.Msg m, SimpleDateFormat fmt) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.END);
        LinearLayout b = new LinearLayout(this);
        b.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable g = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{Color.parseColor("#7C3AED"), Color.parseColor("#A855F7")});
        g.setCornerRadius(Ui.dp(this, 18));
        b.setBackground(g);
        int pp = Ui.dp(this, 12);
        b.setPadding(pp, pp, pp, Ui.dp(this, 8));
        TextView body = Ui.body(this, m.body);
        body.setTextColor(Color.WHITE);
        body.setMaxWidth((int) (getResources().getDisplayMetrics().widthPixels * 0.72));
        b.addView(body);
        TextView time = new TextView(this);
        time.setText(fmt.format(new Date(m.ts)));
        time.setTextColor(Color.parseColor("#DDD6FE"));
        time.setTextSize(10);
        time.setGravity(Gravity.END);
        b.addView(time);
        row.addView(b);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rp.setMargins(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));
        row.setLayoutParams(rp);
        return row;
    }

    private View agentBubble(ModStore.Msg m, SimpleDateFormat fmt) {
        ModStore.Agent a = agentByName(m.speaker);
        int color = a != null ? colorFor(a)
                : ("moderator".equals(m.kind) ? Color.parseColor("#EAB308") : Ui.DIM);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rp.setMargins(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));
        row.setLayoutParams(rp);

        TextView av = new TextView(this);
        av.setText(initials(m.speaker));
        av.setTextColor(Color.WHITE);
        av.setTextSize(14);
        av.setTypeface(av.getTypeface(), Typeface.BOLD);
        av.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        av.setBackground(g);
        int ad = Ui.dp(this, 42);
        LinearLayout.LayoutParams avLp = new LinearLayout.LayoutParams(ad, ad);
        avLp.setMargins(0, Ui.dp(this, 2), Ui.dp(this, 10), 0);
        av.setLayoutParams(avLp);
        row.addView(av);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = new TextView(this);
        name.setText(m.speaker);
        name.setTextColor(color);
        name.setTextSize(15);
        name.setTypeface(name.getTypeface(), Typeface.BOLD);
        head.addView(name);
        if (a != null) {
            TextView badge = new TextView(this);
            badge.setText("Division " + a.targetIdx + ("moderator".equals(m.kind) ? " · mod" : ""));
            badge.setTextColor(Color.WHITE);
            badge.setTextSize(10);
            badge.setBackground(Ui.pillBg(Color.argb(70, Color.red(color), Color.green(color), Color.blue(color)), this));
            int bp = Ui.dp(this, 6);
            badge.setPadding(bp, Ui.dp(this, 2), bp, Ui.dp(this, 2));
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            blp.setMargins(Ui.dp(this, 8), 0, 0, 0);
            badge.setLayoutParams(blp);
            head.addView(badge);
        }
        TextView time = new TextView(this);
        time.setText("  " + fmt.format(new Date(m.ts)));
        time.setTextColor(Ui.DIM);
        time.setTextSize(11);
        head.addView(time);
        col.addView(head);

        LinearLayout bubble = new LinearLayout(this);
        bubble.setBackground(Ui.rounded(Color.parseColor("#2A2438"), 18, this));
        int pp = Ui.dp(this, 12);
        bubble.setPadding(pp, pp, pp, pp);
        TextView body = Ui.body(this, m.body);
        body.setTextColor(Ui.TEXT);
        body.setMaxWidth((int) (getResources().getDisplayMetrics().widthPixels * 0.68));
        bubble.addView(body);
        LinearLayout.LayoutParams bubLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bubLp.setMargins(0, Ui.dp(this, 4), 0, 0);
        bubble.setLayoutParams(bubLp);
        col.addView(bubble);

        row.addView(col);
        return row;
    }

    private ModStore.Agent agentByName(String name) {
        for (ModStore.Agent a : members) if (a.name.equals(name)) return a;
        if (moderator != null && moderator.name.equals(name)) return moderator;
        return null;
    }

    private void exportTranscript() {
        List<ModStore.Msg> msgs = store.messages(roomId);
        if (msgs.isEmpty()) { toast("Transkrip masih kosong"); return; }
        StringBuilder sb = new StringBuilder();
        sb.append("MUSE ROOM — ").append(room.title).append("\n");
        sb.append("Tugas utama: ").append(room.mainTask).append("\n");
        sb.append("Mode: ").append(room.mode).append(" • Status: ").append(room.status).append("\n\n");
        for (ModStore.Msg m : msgs) {
            sb.append("[").append("pilot".equals(m.kind) ? "PILOT" : m.speaker).append("] ");
            sb.append(m.body).append("\n\n");
        }
        String name = "muse-room-" + roomId + "-" + System.currentTimeMillis() + ".txt";
        try {
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            v.put(MediaStore.MediaColumns.MIME_TYPE, "text/plain");
            v.put(MediaStore.MediaColumns.RELATIVE_PATH,
                    Environment.DIRECTORY_DOWNLOADS + "/MuseRoom");
            Uri uri = getContentResolver().insert(
                    MediaStore.Files.getContentUri("external_primary"), v);
            if (uri == null) throw new IllegalStateException("MediaStore gagal");
            OutputStream out = getContentResolver().openOutputStream(uri);
            if (out == null) throw new IllegalStateException("OutputStream gagal");
            out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
            out.close();
            toast("Tersimpan: Download/MuseRoom/" + name);
        } catch (Exception e) {
            toast("Export gagal: " + e.getMessage());
        }
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (room != null) refresh();
    }

    @Override
    protected void onDestroy() {
        nativeStopped = true;
        try { unregisterReceiver(workerReceiver); } catch (Throwable ignored) { }
        if (store != null) store.closeQuietly();
        super.onDestroy();
    }
}
