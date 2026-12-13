package com.facebook.aura.mod;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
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
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Group-chat room UI over the pilot-relay / native-Hatch engines.
 * Agent messages = left bubbles with avatar+name, pilot = right bubbles,
 * main order pinned on top, composer at the bottom. Engine loop unchanged.
 */
public class ModRoomActivity extends Activity {

    public static final String EXTRA_ROOM_ID = "room_id";

    private static final int[] AGENT_COLORS = {
            Color.parseColor("#F472B6"), Color.parseColor("#38BDF8"),
            Color.parseColor("#A78BFA"), Color.parseColor("#34D399"),
            Color.parseColor("#FBBF24"), Color.parseColor("#F87171"),
            Color.parseColor("#22D3EE"), Color.parseColor("#FB923C"),
    };
    private static final int PILOT_COLOR = Color.parseColor("#C4B5FD");

    private ModStore store;
    private long roomId;
    private SharedPreferences prefs;
    private boolean engineNative = true;

    private TextView titleView;
    private TextView subtitleView;
    private TextView statusView;
    private TextView pinnedView;
    private LinearLayout chipsBox;
    private LinearLayout messagesBox;
    private ScrollView messagesScroll;
    private LinearLayout actionBar;
    private LinearLayout controlsBar;
    private EditText composerField;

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
    private EditText relayReplyField;
    private Button engineQuickBtn;
    private Button modeQuickBtn;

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
        root.setBackgroundColor(Ui.BG);

        // ---- header (group title + members + status) ----
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setBackgroundColor(Ui.CARD);
        int hp = Ui.dp(this, 10);
        header.setPadding(hp, hp, hp, hp);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView groupAvatar = avatarView(initials(room.title), Color.parseColor("#6D28D9"), 44);
        header.addView(groupAvatar);

        LinearLayout headText = new LinearLayout(this);
        headText.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams htLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        htLp.setMargins(Ui.dp(this, 10), 0, Ui.dp(this, 6), 0);
        headText.setLayoutParams(htLp);
        titleView = new TextView(this);
        titleView.setTextColor(Ui.TEXT);
        titleView.setTextSize(17);
        titleView.setTypeface(titleView.getTypeface(), Typeface.BOLD);
        titleView.setMaxLines(1);
        titleView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        headText.addView(titleView);
        subtitleView = Ui.dim(this, "");
        subtitleView.setMaxLines(1);
        subtitleView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        headText.addView(subtitleView);
        statusView = Ui.dim(this, "");
        statusView.setTextSize(11);
        headText.addView(statusView);
        header.addView(headText);
        root.addView(header);

        // ---- quick action chips (engine/mode/export/...) ----
        HorizontalScrollView chipsScroll = new HorizontalScrollView(this);
        chipsScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout quickRow = new LinearLayout(this);
        quickRow.setOrientation(LinearLayout.HORIZONTAL);
        quickRow.setPadding(Ui.dp(this, 6), Ui.dp(this, 4), Ui.dp(this, 6), Ui.dp(this, 4));
        quickRow.setBackgroundColor(Ui.CARD);
        Button engineBtn = smallGhost("Mesin: Native");
        engineQuickBtn = engineBtn;
        engineBtn.setOnClickListener(v -> {
            engineNative = !engineNative;
            prefs.edit().putString("engine", engineNative ? "native" : "relay").apply();
            if (!engineNative) nativeStopped = true;
            refresh();
            toast(engineNative ? "Mesin Native Hatch aktif" : "Mesin Relay aktif");
        });
        quickRow.addView(engineBtn);
        Button modeBtn = smallGhost("Mode: Pilot");
        modeQuickBtn = modeBtn;
        modeBtn.setOnClickListener(v -> {
            room.mode = "pilot".equals(room.mode) ? "auto" : "pilot";
            store.saveRoom(room);
            refresh();
            toast("Mode: " + room.mode);
        });
        quickRow.addView(modeBtn);
        Button conclBtn = smallGhost("Simpulkan");
        conclBtn.setOnClickListener(v -> {
            if (moderator == null) { toast("Room ini tidak punya moderator"); return; }
            room.status = "mod";
            room.turnApproved = 0;
            store.saveRoom(room);
            refresh();
        });
        quickRow.addView(conclBtn);
        Button exportBtn = smallGhost("Export");
        exportBtn.setOnClickListener(v -> exportTranscript());
        quickRow.addView(exportBtn);
        Button stopBtn = smallGhost("Selesai");
        stopBtn.setOnClickListener(v -> {
            room.status = "done";
            store.saveRoom(room);
            store.addMessage(roomId, "PILOT", "system", "Pilot menutup room.");
            refresh();
        });
        quickRow.addView(stopBtn);
        chipsScroll.addView(quickRow);
        root.addView(chipsScroll);

        // ---- pinned main order ----
        LinearLayout pinned = new LinearLayout(this);
        pinned.setOrientation(LinearLayout.HORIZONTAL);
        pinned.setBackgroundColor(Ui.CARD2);
        pinned.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));
        pinned.setGravity(Gravity.CENTER_VERTICAL);
        TextView pinIcon = Ui.body(this, "📌");
        pinned.addView(pinIcon);
        pinnedView = Ui.dim(this, "");
        LinearLayout.LayoutParams pinLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        pinLp.setMargins(Ui.dp(this, 8), 0, Ui.dp(this, 8), 0);
        pinnedView.setLayoutParams(pinLp);
        pinnedView.setMaxLines(2);
        pinnedView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        pinned.addView(pinnedView);
        TextView pinEdit = Ui.body(this, "Ubah");
        pinEdit.setTextColor(Ui.ACCENT);
        pinned.addView(pinEdit);
        pinned.setOnClickListener(v -> editMainTaskDialog());
        root.addView(pinned);

        // ---- member chips (tap = suruh bicara) ----
        HorizontalScrollView memberScroll = new HorizontalScrollView(this);
        memberScroll.setHorizontalScrollBarEnabled(false);
        chipsBox = new LinearLayout(this);
        chipsBox.setOrientation(LinearLayout.HORIZONTAL);
        chipsBox.setPadding(Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 6));
        memberScroll.addView(chipsBox);
        root.addView(memberScroll);

        // ---- messages ----
        messagesBox = new LinearLayout(this);
        messagesBox.setOrientation(LinearLayout.VERTICAL);
        int mp = Ui.dp(this, 10);
        messagesBox.setPadding(mp, mp, mp, mp);
        messagesScroll = new ScrollView(this);
        messagesScroll.setFillViewport(true);
        messagesScroll.addView(messagesBox);
        LinearLayout.LayoutParams msLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        messagesScroll.setLayoutParams(msLp);
        root.addView(messagesScroll);

        // ---- contextual action bar (approve / relay reply / done) ----
        actionBar = new LinearLayout(this);
        actionBar.setOrientation(LinearLayout.VERTICAL);
        actionBar.setPadding(Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 8));
        actionBar.setBackgroundColor(Ui.CARD);
        root.addView(actionBar);

        // ---- transport controls (native) ----
        controlsBar = new LinearLayout(this);
        controlsBar.setOrientation(LinearLayout.HORIZONTAL);
        controlsBar.setPadding(Ui.dp(this, 10), Ui.dp(this, 6), Ui.dp(this, 10), Ui.dp(this, 6));
        controlsBar.setBackgroundColor(Ui.CARD);
        Button startBtn = Ui.primary(this, "▶ Mulai");
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        bLp.setMargins(0, 0, Ui.dp(this, 6), 0);
        startBtn.setLayoutParams(bLp);
        startBtn.setTag("nativeStart");
        startBtn.setOnClickListener(v -> startNativeLoop());
        controlsBar.addView(startBtn);
        Button pauseBtn = Ui.ghost(this, "Jeda/Lanjut");
        LinearLayout.LayoutParams bLp2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        bLp2.setMargins(0, 0, Ui.dp(this, 6), 0);
        pauseBtn.setLayoutParams(bLp2);
        pauseBtn.setTag("nativePause");
        pauseBtn.setOnClickListener(v -> {
            nativePaused = !nativePaused;
            postStatus(nativePaused ? "Loop dijeda pilot." : "Loop lanjut.");
        });
        controlsBar.addView(pauseBtn);
        Button stopLoopBtn = Ui.ghost(this, "Stop");
        LinearLayout.LayoutParams bLp3 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        stopLoopBtn.setLayoutParams(bLp3);
        stopLoopBtn.setTag("nativeStop");
        stopLoopBtn.setOnClickListener(v -> {
            nativeStopped = true;
            postStatus("Stop loop diminta pilot...");
        });
        controlsBar.addView(stopLoopBtn);
        root.addView(controlsBar);

        // ---- composer ----
        LinearLayout composer = new LinearLayout(this);
        composer.setOrientation(LinearLayout.HORIZONTAL);
        composer.setPadding(Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 10));
        composer.setGravity(Gravity.CENTER_VERTICAL);
        composerField = new EditText(this);
        composerField.setHint("Kirim pesan pilot...");
        composerField.setHintTextColor(Ui.DIM);
        composerField.setTextColor(Ui.TEXT);
        composerField.setBackground(Ui.rounded(Ui.CARD2, 24, this));
        int cp = Ui.dp(this, 12);
        composerField.setPadding(cp, cp, cp, cp);
        composerField.setTextSize(15);
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        composerField.setLayoutParams(cLp);
        composer.addView(composerField);
        Button sendBtn = new Button(this);
        sendBtn.setText("➤");
        sendBtn.setTextColor(Color.WHITE);
        sendBtn.setBackground(Ui.rounded(Ui.ACCENT, 24, this));
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48));
        sLp.setMargins(Ui.dp(this, 8), 0, 0, 0);
        sendBtn.setLayoutParams(sLp);
        sendBtn.setOnClickListener(v -> injectPilot());
        composer.addView(sendBtn);
        root.addView(composer);

        setContentView(root);
        refresh();
    }

    private Button smallGhost(String text) {
        Button b = Ui.ghost(this, text);
        b.setTextSize(12);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, Ui.dp(this, 6), 0);
        b.setLayoutParams(lp);
        return b;
    }

    private TextView avatarView(String initials, int color, int sizeDp) {
        TextView v = new TextView(this);
        v.setText(initials);
        v.setTextColor(Color.WHITE);
        v.setTextSize(sizeDp >= 44 ? 16 : 13);
        v.setTypeface(v.getTypeface(), Typeface.BOLD);
        v.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        v.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, sizeDp), Ui.dp(this, sizeDp));
        v.setLayoutParams(lp);
        return v;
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
        if (mentioned != null) {
            room.nextIdx = indexOf(mentioned);
        } else {
            room.nextIdx = indexOf(speaker) + 1;
        }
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
        if (!engineNative) { toast("Aktifkan Mesin Native Hatch dulu"); return; }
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
    }

    private void nativeLoop() {
        nativeRunning = true;
        nativeSending = false;
        try {
            while (!nativeStopped) {
                reload();
                if (room == null || "done".equals(room.status)) break;
                ModStore.Agent speaker = currentSpeaker();
                if (speaker == null) break;
                boolean concluding = "mod".equals(room.status);

                if ("pilot".equals(room.mode) && room.turnApproved == 0) {
                    postStatus("Menunggu aba-aba untuk " + speaker.name + "...");
                    while (!nativeStopped) {
                        reload();
                        if (room == null || "done".equals(room.status) || room.turnApproved == 1) break;
                        sleepPoll();
                    }
                    if (nativeStopped) break;
                    reload();
                    if (room == null || "done".equals(room.status)) break;
                    speaker = currentSpeaker();
                    if (speaker == null) break;
                    concluding = "mod".equals(room.status);
                }

                while (nativePaused && !nativeStopped) sleepPoll();
                if (nativeStopped) break;

                String hidden;
                String text;
                if (concluding) {
                    hidden = "Anda " + speaker.name + ", moderator room diskusi. Tugas tetapmu: " + speaker.task
                            + ". Tugas utama room: " + room.mainTask;
                    text = "Transkrip penuh room:\n" + transcriptTail(12000)
                            + "\n\nTulis simpulan akhir diskusi: hasil utama, keputusan/kesepakatan, dan langkah berikutnya. Ringkas dan jelas (maks ~4 paragraf).";
                } else {
                    hidden = "Anda adalah " + speaker.name + ", anggota room diskusi multi-agent. Tugas tetapmu: " + speaker.task
                            + ". Tugas utama room (perintah pilot): " + room.mainTask
                            + ". Balasanmu akan diteruskan ke agent berikutnya. Boleh @mention nama agent lain untuk menyerahkan giliran, atau @pilot bila butuh keputusan pilot.";
                    text = "Transkrip room sejauh ini:\n" + transcriptTail(6000)
                            + "\n\nBerikan kontribusi berikutnya sebagai " + speaker.name + " sesuai tugasmu (maks ~3 paragraf, jangan ulangi pesan orang lain).";
                }

                postStatus((concluding ? "Moderator " : "") + speaker.name + " sedang mengetik…");
                nativeSending = true;
                mainHandler.post(this::refresh);
                HatchBridge.Result res = HatchBridge.sendAndWait(
                        getApplicationContext(), text, hidden, 180_000L, () -> nativeStopped);
                nativeSending = false;
                if (nativeStopped) break;

                if (res.error != null) {
                    reload();
                    store.addMessage(roomId, "SISTEM", "system",
                            "Native gagal untuk " + speaker.name + ": " + res.error);
                    nativePaused = true;
                    postStatus("Error pada " + speaker.name + ". Perbaiki lalu tekan ▶ Mulai untuk retry.");
                    mainHandler.post(this::refresh);
                    while (nativePaused && !nativeStopped) sleepPoll();
                    continue;
                }

                String reply = res.reply == null ? "" : res.reply.trim();
                reload();
                ModStore.Agent spk = speaker;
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

    private void sleepPoll() {
        try { Thread.sleep(300); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    private void postStatus(String s) {
        mainHandler.post(() -> { if (statusView != null) statusView.setText(s); });
    }

    // ---------- UI refresh (group chat) ----------

    private void refresh() {
        reload();
        if (room == null) return;
        titleView.setText(room.title);

        StringBuilder sub = new StringBuilder("Pilot");
        for (ModStore.Agent a : members) sub.append(" • ").append(a.name);
        if (moderator != null && indexOf(moderator) < 0) sub.append(" • ").append(moderator.name).append(" (mod)");
        subtitleView.setText(sub.toString());

        String st = room.status + " • " + room.mode + " • ronde "
                + Math.min(Math.max(1, room.curRound), room.maxRounds) + "/" + room.maxRounds
                + (engineNative ? " • Native" : " • Relay");
        if (room.awaitingPilot == 1) st = "⚠ " + st + " — ada yang manggil @pilot";
        statusView.setText(st);
        statusView.setTextColor(room.awaitingPilot == 1 ? Ui.WARN : Ui.DIM);

        pinnedView.setText(room.mainTask == null || room.mainTask.isEmpty()
                ? "(perintah utama kosong — tap untuk isi)" : room.mainTask);
        pinnedView.setTextColor(room.awaitingPilot == 1 ? Ui.WARN : Ui.TEXT);

        if (modeQuickBtn != null) {
            modeQuickBtn.setText("Mode: " + ("pilot".equals(room.mode) ? "Pilot" : "Auto"));
        }
        if (engineQuickBtn != null) {
            engineQuickBtn.setText(engineNative ? "Mesin: Native" : "Mesin: Relay");
        }

        rebuildChips();
        rebuildActionBar();
        controlsBar.setVisibility(engineNative ? View.VISIBLE : View.GONE);
        refreshTranscript();
    }

    private void rebuildChips() {
        chipsBox.removeAllViews();
        ModStore.Agent speaker = currentSpeaker();
        TextView pilotChip = chip("Lu (Pilot)", true);
        chipsBox.addView(pilotChip);
        for (ModStore.Agent a : members) {
            boolean isCurrent = speaker != null && speaker.id == a.id && !"done".equals(room.status);
            boolean isMod = moderator != null && a.id == moderator.id;
            TextView chip = chip((isCurrent ? "● " : "") + a.name + (isMod ? " 👑" : ""), isCurrent);
            chip.setOnClickListener(v -> {
                room.forcedId = a.id;
                room.nextIdx = indexOf(a);
                room.turnApproved = 1;
                if ("mod".equals(room.status)) room.status = "live";
                store.saveRoom(room);
                refresh();
                toast(a.name + " bicara berikutnya");
            });
            chipsBox.addView(chip);
        }
        if (moderator != null && indexOf(moderator) < 0) {
            TextView chip = chip("👑 " + moderator.name + " (mod)", "mod".equals(room.status));
            chipsBox.addView(chip);
        }
    }

    private TextView chip(String text, boolean active) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextSize(13);
        v.setPadding(Ui.dp(this, 12), Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 6));
        v.setTextColor(active ? Color.WHITE : Ui.TEXT);
        GradientDrawable g = Ui.rounded(active ? Ui.ACCENT : Ui.CARD2, 16, this);
        v.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, Ui.dp(this, 6), 0);
        v.setLayoutParams(lp);
        return v;
    }

    private void rebuildActionBar() {
        actionBar.removeAllViews();
        actionBar.setVisibility(View.GONE);
        if (room == null) return;
        boolean done = "done".equals(room.status);
        ModStore.Agent speaker = currentSpeaker();

        if (done) {
            TextView t = Ui.dim(this, "✅ Diskusi selesai — export transkrip pakai tombol Export di atas.");
            actionBar.addView(t);
            actionBar.setVisibility(View.VISIBLE);
            return;
        }
        if (speaker == null) return;

        if (gated()) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            TextView label = Ui.body(this, "Giliran " + speaker.name + " menunggu kamu");
            LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            label.setLayoutParams(lLp);
            row.addView(label);
            Button approve = Ui.primary(this, "Setujui");
            approve.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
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
            // Relay: prompt preview + copy/open + paste reply row
            currentPrompt = buildPrompt(speaker, "mod".equals(room.status));
            TextView preview = Ui.dim(this, "Prompt untuk " + speaker.name + ":\n" + currentPrompt);
            preview.setMaxLines(4);
            preview.setEllipsize(android.text.TextUtils.TruncateAt.END);
            actionBar.addView(preview);
            Button copyBtn = Ui.primary(this, "Salin Prompt & Buka Muse " + speaker.name);
            copyBtn.setOnClickListener(v -> copyAndOpen());
            actionBar.addView(copyBtn);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            relayReplyField = Ui.field(this, "Tempel reply " + speaker.name + " dari Muse...", false);
            LinearLayout.LayoutParams rfLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            relayReplyField.setLayoutParams(rfLp);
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
            // Native, not gated: slim status line (loop controls below)
            TextView t = Ui.dim(this, nativeRunning
                    ? (nativeSending ? speaker.name + " sedang mengetik…" : "Loop native jalan — giliran " + speaker.name)
                    : "Siap. Tap ▶ Mulai untuk menjalankan giliran " + speaker.name + ".");
            actionBar.addView(t);
            actionBar.setVisibility(View.VISIBLE);
        }
        if (currentSpeaker() != null && !gated() && engineNative) {
            currentPrompt = buildPrompt(currentSpeaker(), "mod".equals(room.status));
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
                LinearLayout row = new LinearLayout(this);
                row.setGravity(Gravity.CENTER);
                TextView pill = new TextView(this);
                pill.setText(m.body);
                pill.setTextColor(Ui.DIM);
                pill.setTextSize(12);
                pill.setBackground(Ui.rounded(Ui.CARD2, 12, this));
                int pp = Ui.dp(this, 8);
                pill.setPadding(pp, Ui.dp(this, 4), pp, Ui.dp(this, 4));
                row.addView(pill);
                LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rp.setMargins(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
                row.setLayoutParams(rp);
                messagesBox.addView(row);
            } else if ("pilot".equals(m.kind)) {
                messagesBox.addView(bubble(m, true, PILOT_COLOR, fmt));
            } else {
                ModStore.Agent a = agentByName(m.speaker);
                int color = a != null ? colorFor(a)
                        : ("moderator".equals(m.kind) ? Color.parseColor("#EAB308") : Ui.DIM);
                messagesBox.addView(bubble(m, false, color, fmt));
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

    private ModStore.Agent agentByName(String name) {
        for (ModStore.Agent a : members) if (a.name.equals(name)) return a;
        if (moderator != null && moderator.name.equals(name)) return moderator;
        return null;
    }

    private View bubble(ModStore.Msg m, boolean mine, int nameColor, SimpleDateFormat fmt) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(mine ? Gravity.END : Gravity.START);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rp.setMargins(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));
        row.setLayoutParams(rp);

        int avatarSize = 36;
        if (!mine) {
            TextView av = new TextView(this);
            av.setText(initials(m.speaker));
            av.setTextColor(Color.WHITE);
            av.setTextSize(13);
            av.setTypeface(av.getTypeface(), Typeface.BOLD);
            av.setGravity(Gravity.CENTER);
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(nameColor);
            av.setBackground(g);
            LinearLayout.LayoutParams avLp = new LinearLayout.LayoutParams(
                    Ui.dp(this, avatarSize), Ui.dp(this, avatarSize));
            avLp.setMargins(0, 0, Ui.dp(this, 8), 0);
            av.setLayoutParams(avLp);
            row.addView(av);
        }

        LinearLayout b = new LinearLayout(this);
        b.setOrientation(LinearLayout.VERTICAL);
        int bg = mine ? Color.parseColor("#4C1D95") : Ui.CARD;
        b.setBackground(Ui.rounded(bg, 16, this));
        int pp = Ui.dp(this, 10);
        b.setPadding(pp, pp, pp, pp);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        b.setLayoutParams(bLp);

        TextView name = new TextView(this);
        name.setText(mine ? "Lu (Pilot)" : m.speaker
                + ("moderator".equals(m.kind) ? " · moderator" : ""));
        name.setTextColor(mine ? PILOT_COLOR : nameColor);
        name.setTextSize(13);
        name.setTypeface(name.getTypeface(), Typeface.BOLD);
        b.addView(name);

        TextView body = Ui.body(this, m.body);
        body.setTextColor(Ui.TEXT);
        body.setMaxWidth((int) (getResources().getDisplayMetrics().widthPixels * 0.72));
        b.addView(body);

        TextView time = new TextView(this);
        time.setText(fmt.format(new Date(m.ts)));
        time.setTextColor(Ui.DIM);
        time.setTextSize(10);
        time.setGravity(Gravity.END);
        b.addView(time);

        row.addView(b);
        return row;
    }

    private void exportTranscript() {
        List<ModStore.Msg> msgs = store.messages(roomId);
        if (msgs.isEmpty()) { toast("Transkrip masih kosong"); return; }
        StringBuilder sb = new StringBuilder();
        sb.append("MUSE ROOM (relay) — ").append(room.title).append("\n");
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
        if (store != null) store.closeQuietly();
        super.onDestroy();
    }
}
