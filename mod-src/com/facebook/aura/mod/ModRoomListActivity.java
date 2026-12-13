package com.facebook.aura.mod;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class ModRoomListActivity extends Activity {

    private ModStore store;
    private LinearLayout list;
    private LinearLayout memberBox;
    private EditText titleField;
    private EditText taskField;
    private EditText roundsField;
    private Spinner modeSpinner;
    private Spinner moderatorSpinner;
    private final Map<Long, CheckBox> memberChecks = new HashMap<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new ModStore(this);
        LinearLayout root = Ui.screen(this);
        root.setBackground(Ui.gradientBg());
        root.addView(Ui.title(this, "Room Relay"));
        root.addView(Ui.dim(this, "Buat room: centang agent anggota, tugas utama, ronde, mode, moderator. "
                + "Di dalam room, pilot me-relay prompt & reply antar Muse tiap agent."));

        LinearLayout form = Ui.card(this);
        titleField = Ui.field(this, "Judul room", false);
        taskField = Ui.field(this, "Tugas utama room (perintah awal untuk semua agent)", true);
        roundsField = Ui.field(this, "Max ronde (angka, mis. 3)", false);
        roundsField.setText("3");
        roundsField.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);

        modeSpinner = new Spinner(this);
        modeSpinner.setAdapter(new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item,
                new String[]{"Pilot — tiap giliran nunggu aba-aba lu", "Auto — urutan otomatis, lu tetap me-relay paste reply"}));

        moderatorSpinner = new Spinner(this);
        form.addView(Ui.dim(this, "Judul & tugas utama:"));
        form.addView(titleField);
        form.addView(taskField);
        form.addView(roundsField);
        form.addView(Ui.dim(this, "Mode:"));
        form.addView(modeSpinner);
        form.addView(Ui.dim(this, "Moderator (menyimpulkan di akhir via relay):"));
        form.addView(moderatorSpinner);
        form.addView(Ui.dim(this, "Anggota agent (centang minimal 1):"));
        memberBox = new LinearLayout(this);
        memberBox.setOrientation(LinearLayout.VERTICAL);
        form.addView(memberBox);

        Button create = Ui.primary(this, "Buat Room");
        create.setOnClickListener(v -> createRoom());
        form.addView(create);
        root.addView(form);

        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        root.addView(list);
        setContentView(Ui.scrollWith(this, root));
    }

    private void createRoom() {
        String title = titleField.getText().toString().trim();
        String task = taskField.getText().toString().trim();
        if (title.isEmpty()) { Toast.makeText(this, "Judul room wajib diisi", Toast.LENGTH_SHORT).show(); return; }
        if (task.isEmpty()) { Toast.makeText(this, "Tugas utama wajib diisi", Toast.LENGTH_SHORT).show(); return; }
        List<Long> members = new ArrayList<>();
        for (Map.Entry<Long, CheckBox> e : memberChecks.entrySet()) {
            if (e.getValue().isChecked()) members.add(e.getKey());
        }
        if (members.isEmpty()) { Toast.makeText(this, "Centang minimal 1 agent anggota", Toast.LENGTH_SHORT).show(); return; }
        int rounds = 3;
        try { rounds = Math.max(1, Integer.parseInt(roundsField.getText().toString().trim())); } catch (Exception ignored) { }

        ModStore.Room r = new ModStore.Room();
        r.title = title;
        r.mainTask = task;
        r.maxRounds = rounds;
        r.mode = modeSpinner.getSelectedItemPosition() == 0 ? "pilot" : "auto";
        long modId = 0;
        int modPos = moderatorSpinner.getSelectedItemPosition();
        List<ModStore.Agent> agents = store.agents();
        if (modPos > 0 && modPos - 1 < agents.size()) modId = agents.get(modPos - 1).id;
        r.moderatorId = modId;
        store.createRoom(r, members);
        Toast.makeText(this, "Room dibuat", Toast.LENGTH_SHORT).show();
        rebuild();
    }

    @Override
    protected void onResume() {
        super.onResume();
        rebuildFormAgents();
        rebuild();
    }

    private void rebuildFormAgents() {
        memberBox.removeAllViews();
        memberChecks.clear();
        List<ModStore.Agent> agents = store.agents();
        List<String> modLabels = new ArrayList<>();
        modLabels.add("Tidak ada moderator");
        for (ModStore.Agent a : agents) {
            modLabels.add(a.name);
            CheckBox cb = new CheckBox(this);
            cb.setText(a.name + " (Target " + a.targetIdx + ")");
            cb.setTextColor(Ui.TEXT);
            memberChecks.put(a.id, cb);
            memberBox.addView(cb);
        }
        moderatorSpinner.setAdapter(new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item, modLabels));
        if (agents.isEmpty()) {
            memberBox.addView(Ui.dim(this, "Belum ada agent — buat dulu di menu Agent."));
        }
    }

    private void rebuild() {
        list.removeAllViews();
        List<ModStore.Room> rooms = store.rooms();
        if (rooms.isEmpty()) {
            list.addView(Ui.dim(this, "Belum ada room."));
            return;
        }
        for (ModStore.Room r : rooms) {
            LinearLayout card = Ui.card(this);
            card.addView(Ui.body(this, r.title));
            card.addView(Ui.dim(this, "Status: " + r.status + " • Mode: " + r.mode
                    + " • Ronde " + r.curRound + "/" + r.maxRounds + " • Anggota: " + store.members(r.id).size()));
            card.addView(Ui.dim(this, r.mainTask));
            Button open = Ui.primary(this, "Buka Room di Muse");
            open.setOnClickListener(v -> {
                Intent i = new Intent(this, ModRoomActivity.class);
                i.putExtra(ModRoomActivity.EXTRA_ROOM_ID, r.id);
                i.putExtra(ModRoomActivity.EXTRA_OPEN_NATIVE, true);
                startActivity(i);
            });
            card.addView(open);
            list.addView(card);
        }
    }

    @Override
    protected void onDestroy() {
        if (store != null) store.closeQuietly();
        super.onDestroy();
    }
}
