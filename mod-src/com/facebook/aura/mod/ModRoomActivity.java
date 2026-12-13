package com.facebook.aura.mod;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Pilot-relay room inside the modded Muse app.
 * Flow per turn: prompt dibuat room -> pilot salin & buka Muse target agent
 * -> pilot tempel/kirim di Muse -> salin reply -> tempel balik di sini -> lanjut.
 * State tersimpan di DB, jadi room bisa ditinggal/diambil lagi kapan pun.
 */
public class ModRoomActivity extends Activity {

    public static final String EXTRA_ROOM_ID = "room_id";

    private ModStore store;
    private long roomId;

    private TextView titleView;
    private TextView statusView;
    private TextView speakerView;
    private TextView promptView;
    private TextView transcriptView;
    private ScrollView transcriptScroll;
    private EditText mainTaskField;
    private EditText pilotField;
    private EditText replyField;
    private Button approveBtn;
    private Button copyOpenBtn;
    private Button skipBtn;
    private Button saveReplyBtn;
    private LinearLayout forceBox;

    private ModStore.Room room;
    private List<ModStore.Agent> members = new ArrayList<>();
    private ModStore.Agent moderator;
    private String currentPrompt = "";

    // Native Hatch engine state
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private boolean engineNative = true;
    private Button engineBtn;
    private Button nativeStartBtn;
    private Button nativePauseBtn;
    private volatile boolean nativeRunning = false;
    private volatile boolean nativePaused = false;
    private volatile boolean nativeStopped = false;
    private volatile boolean nativeSending = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new ModStore(this);
        prefs = getSharedPreferences("aura_mod_prefs", MODE_PRIVATE);
        engineNative = !"relay".equals(prefs.getString("engine", "native"));
        roomId = getIntent().getLongExtra(EXTRA_ROOM_ID, 0);
        reload();
        if (room == null) { finish(); return; }

        LinearLayout root = Ui.screen(this);
        titleView = Ui.title(this, "Room: " + room.title);
        root.addView(titleView);
        statusView = Ui.dim(this, "");
        root.addView(statusView);

        // Pilot panel
        LinearLayout pilot = Ui.card(this);
        pilot.addView(Ui.body(this, "PILOT — Perintah Utama"));
        mainTaskField = Ui.field(this, "Perintah utama room (ganti kapan saja)", true);
        mainTaskField.setText(room.mainTask);
        pilot.addView(mainTaskField);
        Button applyMain = Ui.primary(this, "Terapkan Perintah Utama");
        applyMain.setOnClickListener(v -> applyMainTask());
        pilot.addView(applyMain);
        pilotField = Ui.field(this, "Pesan pilot ke transkrip (instruksi tambahan...)", false);
        pilot.addView(pilotField);
        Button sendPilot = Ui.ghost(this, "Kirim Pesan Pilot");
        sendPilot.setOnClickListener(v -> injectPilot());
        pilot.addView(sendPilot);
        Button modeBtn = Ui.ghost(this, "Ganti Mode Auto/Pilot");
        modeBtn.setOnClickListener(v -> {
            room.mode = "pilot".equals(room.mode) ? "auto" : "pilot";
            store.saveRoom(room);
            refresh();
            toast("Mode: " + room.mode);
        });
        pilot.addView(modeBtn);
        engineBtn = Ui.ghost(this, "Mesin: Native Hatch");
        engineBtn.setOnClickListener(v -> {
            engineNative = !engineNative;
            prefs.edit().putString("engine", engineNative ? "native" : "relay").apply();
            if (!engineNative) nativeStopped = true;
            refresh();
            toast(engineNative
                    ? "Mesin Native Hatch: giliran dikirim langsung dari dalam app"
                    : "Mesin Relay: prompt disalin pilot ke Muse seperti sebelumnya");
        });
        pilot.addView(engineBtn);
        root.addView(pilot);

        // Current turn / relay card
        LinearLayout turn = Ui.card(this);
        turn.addView(Ui.body(this, "GILIRAN RELAY"));
        speakerView = Ui.body(this, "");
        turn.addView(speakerView);
        approveBtn = Ui.primary(this, "Setujui Giliran Ini (mode Pilot)");
        approveBtn.setOnClickListener(v -> {
            room.turnApproved = 1;
            store.saveRoom(room);
            refresh();
        });
        turn.addView(approveBtn);
        promptView = Ui.dim(this, "");
        turn.addView(promptView);
        copyOpenBtn = Ui.primary(this, "Salin Prompt & Buka Muse Agent Ini");
        copyOpenBtn.setOnClickListener(v -> copyAndOpen());
        turn.addView(copyOpenBtn);
        replyField = Ui.field(this, "Tempel reply agent dari Muse ke sini...", true);
        turn.addView(replyField);
        saveReplyBtn = Ui.primary(this, "Simpan Reply & Lanjut");
        saveReplyBtn.setOnClickListener(v -> saveReply());
        turn.addView(saveReplyBtn);
        skipBtn = Ui.ghost(this, "Skip Giliran Ini");
        skipBtn.setOnClickListener(v -> skipTurn());
        turn.addView(skipBtn);
        root.addView(turn);

        // Native Hatch loop controls
        LinearLayout nativeCard = Ui.card(this);
        nativeCard.addView(Ui.body(this, "NATIVE HATCH (in-process)"));
        nativeStartBtn = Ui.primary(this, "Mulai Otomatis (Native)");
        nativeStartBtn.setOnClickListener(v -> startNativeLoop());
        nativeCard.addView(nativeStartBtn);
        nativePauseBtn = Ui.ghost(this, "Jeda / Lanjut");
        nativePauseBtn.setOnClickListener(v -> {
            nativePaused = !nativePaused;
            if (!nativePaused) { /* resume waits below */ }
            postStatus(nativePaused ? "Loop native dijeda pilot." : "Loop native lanjut.");
            refresh();
        });
        nativeCard.addView(nativePauseBtn);
        Button nativeStopBtn = Ui.danger(this, "Stop Loop Native");
        nativeStopBtn.setOnClickListener(v -> {
            nativeStopped = true;
            postStatus("Stop loop native diminta pilot...");
        });
        nativeCard.addView(nativeStopBtn);
        nativeCard.addView(Ui.dim(this, "Mode Pilot: loop berhenti di tiap giliran menunggu SETUJUI / SKIP / paksa agent. "
                + "Mode Auto: loop jalan sendiri sampai ronde habis / moderator menyimpulkan. "
                + "Balasan asli akan terlihat juga di chat Muse sesi ini."));
        root.addView(nativeCard);

        // Force speaker
        forceBox = Ui.card(this);
        forceBox.addView(Ui.dim(this, "Suruh agent ini bicara berikutnya:"));
        root.addView(forceBox);

        // Finish controls
        LinearLayout finishCard = Ui.card(this);
        Button concludeBtn = Ui.ghost(this, "Simpulkan Sekarang (Moderator)");
        concludeBtn.setOnClickListener(v -> {
            if (moderator == null) { toast("Room ini tidak punya moderator"); return; }
            room.status = "mod";
            room.turnApproved = 0;
            store.saveRoom(room);
            refresh();
        });
        finishCard.addView(concludeBtn);
        Button stopBtn = Ui.danger(this, "Selesai Tanpa Simpulan");
        stopBtn.setOnClickListener(v -> {
            room.status = "done";
            store.saveRoom(room);
            store.addMessage(roomId, "PILOT", "system", "Pilot menutup room.");
            refresh();
        });
        finishCard.addView(stopBtn);
        Button exportBtn = Ui.ghost(this, "Export Transkrip (.txt ke Download/MuseRoom)");
        exportBtn.setOnClickListener(v -> exportTranscript());
        finishCard.addView(exportBtn);
        root.addView(finishCard);

        // Transcript
        LinearLayout tCard = Ui.card(this);
        tCard.addView(Ui.body(this, "Transkrip"));
        transcriptView = Ui.body(this, "");
        transcriptScroll = new ScrollView(this);
        transcriptScroll.addView(transcriptView);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 320));
        tlp.setMargins(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
        transcriptScroll.setLayoutParams(tlp);
        tCard.addView(transcriptScroll);
        root.addView(tCard);

        setContentView(Ui.scrollWith(this, root));
        refresh();
    }

    private void reload() {
        room = store.room(roomId);
        if (room == null) return;
        members = store.members(roomId);
        moderator = room.moderatorId > 0 ? store.agent(room.moderatorId) : null;
    }

    // ---------- state machine ----------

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

    private void applyMainTask() {
        String t = mainTaskField.getText().toString().trim();
        if (t.isEmpty()) { toast("Perintah utama kosong"); return; }
        room.mainTask = t;
        room.awaitingPilot = 0;
        nativePaused = false;
        store.saveRoom(room);
        store.addMessage(roomId, "PILOT", "pilot", "PERINTAH UTAMA BARU: " + t);
        refresh();
        toast("Perintah utama diterapkan");
    }

    private void injectPilot() {
        String t = pilotField.getText().toString().trim();
        if (t.isEmpty()) return;
        pilotField.setText("");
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
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("prompt-" + speaker.name, currentPrompt));
        }
        if ("draft".equals(room.status)) room.status = "live";
        store.saveRoom(room);
        ModStore.Target t = store.target(speaker.targetIdx);
        String pkg = t == null ? "" : t.pkg;
        String err = MuseLauncher.openMuse(this, pkg);
        toast(err == null
                ? "Prompt tersalin. Tempel & kirim di Muse " + speaker.name
                + ", lalu salin balasannya dan tempel balik di room."
                : "Prompt tersalin, tapi Muse target tidak terbuka: " + err);
    }

    private void saveReply() {
        ModStore.Agent speaker = currentSpeaker();
        if (speaker == null) { toast("Room sudah selesai"); return; }
        String reply = replyField.getText().toString().trim();
        if (reply.isEmpty()) { toast("Tempel reply agent dulu"); return; }
        boolean concluding = "mod".equals(room.status);
        String kind = concluding ? "moderator" : "agent";
        store.addMessage(roomId, speaker.name, kind, reply);
        replyField.setText("");
        advance(speaker, reply);
        store.saveRoom(room);
        refresh();
        if ("done".equals(room.status)) toast("Room selesai. Export transkrip bila perlu.");
    }

    private void skipTurn() {
        ModStore.Agent speaker = currentSpeaker();
        if (speaker == null) return;
        store.addMessage(roomId, "PILOT", "system", "Pilot skip giliran " + speaker.name + ".");
        if ("mod".equals(room.status)) {
            room.status = "done";
        } else {
            advance(speaker, null);
        }
        store.saveRoom(room);
        refresh();
    }

    // ---------- native Hatch loop (in-process, no clipboard) ----------

    private void startNativeLoop() {
        if (!engineNative) { toast("Aktifkan Mesin Native Hatch dulu"); return; }
        reload();
        if (room == null || "done".equals(room.status)) { toast("Room sudah selesai"); return; }
        nativeStopped = false;
        if (nativeRunning) {
            nativePaused = false;
            postStatus("Loop native lanjut.");
            return;
        }
        nativePaused = false;
        Thread t = new Thread(this::nativeLoop, "native-room-loop");
        t.start();
        postStatus("Loop native dimulai (mode " + room.mode + ")...");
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
                    postStatus("Mode Pilot: menunggu aba-aba untuk " + speaker.name + " (Setujui / Skip / paksa agent).");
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

                postStatus((concluding ? "Moderator " : "Agent ") + speaker.name + " sedang bicara lewat Hatch asli...");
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
                    postStatus("Error native pada " + speaker.name
                            + ". Perbaiki (login/sesi), lalu tekan Mulai Otomatis untuk retry giliran yang sama.");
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
                    postStatus(spk.name + " memanggil @pilot. Loop menunggu arahanmu (Kirim Pesan Pilot / Lanjut).");
                } else {
                    postStatus("Giliran " + spk.name + " selesai. Lanjut...");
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

    // ---------- UI refresh ----------

    private void refresh() {
        reload();
        if (room == null) return;
        titleView.setText("Room: " + room.title);
        StringBuilder st = new StringBuilder();
        st.append("Status: ").append(room.status)
                .append(" • Mode: ").append(room.mode)
                .append(" • Ronde ").append(Math.min(Math.max(1, room.curRound), room.maxRounds))
                .append("/").append(room.maxRounds);
        if (moderator != null) st.append(" • Moderator: ").append(moderator.name);
        if (room.awaitingPilot == 1) st.append("\n⚠ Agent terakhir memanggil @pilot — tulis arahan di panel pilot.");
        statusView.setText(st.toString());

        ModStore.Agent speaker = currentSpeaker();
        boolean done = "done".equals(room.status);
        approveBtn.setEnabled(!done && gated());
        if (done) {
            speakerView.setText("Room selesai. Transkrip lengkap di bawah; export bila perlu.");
            promptView.setText("");
            currentPrompt = "";
        } else if (speaker == null) {
            speakerView.setText("Room belum punya agent aktif.");
            promptView.setText("");
            currentPrompt = "";
        } else {
            ModStore.Target t = store.target(speaker.targetIdx);
            boolean concluding = "mod".equals(room.status);
            speakerView.setText((concluding ? "SIMPULAN oleh " : "Giliran: ") + speaker.name
                    + "  •  Target " + speaker.targetIdx + (t == null ? "" : " — " + t.label + " (" + t.pkg + ")")
                    + "\nTugas tetap: " + speaker.task);
            if (gated()) {
                promptView.setText("Mode Pilot: tekan \"Setujui Giliran Ini\" untuk membuat prompt-nya.");
                currentPrompt = "";
            } else {
                currentPrompt = buildPrompt(speaker, concluding);
                promptView.setText("PROMPT UNTUK " + speaker.name.toUpperCase() + ":\n" + currentPrompt);
            }
        }
        boolean canRelay = !done && speaker != null && !gated();
        copyOpenBtn.setEnabled(!engineNative && canRelay);
        saveReplyBtn.setEnabled(!engineNative && !done && speaker != null);
        skipBtn.setEnabled(!done && speaker != null && !nativeSending);
        replyField.setEnabled(!engineNative && !done);
        if (engineBtn != null) {
            engineBtn.setText(engineNative ? "Mesin: Native Hatch" : "Mesin: Relay Clipboard");
        }
        if (nativeStartBtn != null) nativeStartBtn.setEnabled(engineNative && !done);
        if (nativePauseBtn != null) nativePauseBtn.setEnabled(engineNative && nativeRunning);
        if (engineNative && speaker != null && !done && !gated()) {
            promptView.setText("MODE NATIVE HATCH — giliran " + speaker.name
                    + " dikirim langsung ke sesi Muse ini.\n\n" + currentPrompt);
        }

        // Force-speaker buttons (rebuilt each refresh; small lists).
        int childCount = forceBox.getChildCount();
        for (int i = childCount - 1; i >= 1; i--) forceBox.removeViewAt(i);
        for (ModStore.Agent a : members) {
            Button b = Ui.ghost(this, "Suruh " + a.name + " bicara");
            b.setOnClickListener(v -> {
                room.forcedId = a.id;
                room.nextIdx = indexOf(a);
                room.turnApproved = 1;
                if ("mod".equals(room.status)) room.status = "live";
                store.saveRoom(room);
                refresh();
            });
            forceBox.addView(b);
        }

        refreshTranscript();
    }

    private void refreshTranscript() {
        List<ModStore.Msg> msgs = store.messages(roomId);
        StringBuilder sb = new StringBuilder();
        if (msgs.isEmpty()) sb.append("(belum ada pesan — mulai dengan Salin Prompt & Buka Muse)");
        for (ModStore.Msg m : msgs) {
            sb.append("[").append("pilot".equals(m.kind) ? "PILOT" : m.speaker.toUpperCase()).append("]\n");
            sb.append(m.body).append("\n\n");
        }
        transcriptView.setText(sb.toString());
        if (transcriptScroll != null) {
            transcriptScroll.post(() -> transcriptScroll.fullScroll(android.view.View.FOCUS_DOWN));
        }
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
