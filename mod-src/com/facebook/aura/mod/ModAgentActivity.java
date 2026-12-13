package com.facebook.aura.mod;

import android.app.Activity;
import android.os.Bundle;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

public class ModAgentActivity extends Activity {

    private ModStore store;
    private LinearLayout list;
    private EditText nameField;
    private EditText taskField;
    private Spinner targetSpinner;
    private Button saveBtn;
    private long editingId = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new ModStore(this);
        LinearLayout root = Ui.screen(this);
        root.setBackground(Ui.gradientBg());
        root.addView(Ui.title(this, "Agent"));
        root.addView(Ui.dim(this, "Tiap agent: nama, tugas/role tetap, dan target install Muse yang dipakai saat gilirannya relay."));

        LinearLayout form = Ui.card(this);
        targetSpinner = new Spinner(this);
        form.addView(Ui.dim(this, "Target akun Muse:"));
        form.addView(targetSpinner);
        nameField = Ui.field(this, "Nama agent (mis. Planner)", false);
        taskField = Ui.field(this, "Tugas / role tetap agent ini di room", true);
        form.addView(nameField);
        form.addView(taskField);
        saveBtn = Ui.primary(this, "Simpan Agent");
        saveBtn.setOnClickListener(v -> saveFromForm());
        form.addView(saveBtn);
        Button cancel = Ui.ghost(this, "Batal Edit");
        cancel.setOnClickListener(v -> clearForm());
        form.addView(cancel);
        root.addView(form);

        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        root.addView(list);
        setContentView(Ui.scrollWith(this, root));
    }

    private List<String> targetLabels() {
        List<String> out = new ArrayList<>();
        for (ModStore.Target t : store.targets()) {
            out.add("Target " + t.idx + " — " + t.label
                    + (MuseLauncher.isInstalled(this, t.pkg) ? " ✓" : " (belum terinstall)"));
        }
        return out;
    }

    private void refreshSpinner() {
        targetSpinner.setAdapter(new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item, targetLabels()));
    }

    private void saveFromForm() {
        String name = nameField.getText().toString().trim();
        String task = taskField.getText().toString().trim();
        if (name.isEmpty()) { Toast.makeText(this, "Nama agent wajib diisi", Toast.LENGTH_SHORT).show(); return; }
        if (task.isEmpty()) { Toast.makeText(this, "Tugas/role agent wajib diisi", Toast.LENGTH_SHORT).show(); return; }
        ModStore.Agent a = new ModStore.Agent();
        a.id = editingId;
        a.name = name;
        a.task = task;
        a.targetIdx = targetSpinner.getSelectedItemPosition() + 1;
        store.saveAgent(a);
        Toast.makeText(this, "Agent tersimpan", Toast.LENGTH_SHORT).show();
        clearForm();
        rebuild();
    }

    private void clearForm() {
        editingId = 0;
        nameField.setText("");
        taskField.setText("");
        targetSpinner.setSelection(0);
        saveBtn.setText("Simpan Agent");
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshSpinner();
        rebuild();
    }

    private void rebuild() {
        list.removeAllViews();
        List<ModStore.Agent> agents = store.agents();
        if (agents.isEmpty()) {
            list.addView(Ui.dim(this, "Belum ada agent. Isi form di atas."));
            return;
        }
        for (ModStore.Agent a : agents) {
            ModStore.Target t = store.target(a.targetIdx);
            LinearLayout card = Ui.card(this);
            card.addView(Ui.body(this, a.name + "  •  Target " + a.targetIdx
                    + (t == null ? "" : " (" + t.label + ")")
                    + (t != null && MuseLauncher.isInstalled(this, t.pkg) ? " ✓" : " (belum terinstall)")));
            card.addView(Ui.dim(this, a.task));
            Button edit = Ui.ghost(this, "Edit");
            edit.setOnClickListener(v -> {
                editingId = a.id;
                nameField.setText(a.name);
                taskField.setText(a.task);
                targetSpinner.setSelection(Math.max(0, a.targetIdx - 1));
                saveBtn.setText("Simpan Perubahan: " + a.name);
            });
            card.addView(edit);
            Button del = Ui.danger(this, "Hapus");
            del.setOnClickListener(v -> {
                store.deleteAgent(a.id);
                if (editingId == a.id) clearForm();
                rebuild();
            });
            card.addView(del);
            list.addView(card);
        }
    }

    @Override
    protected void onDestroy() {
        if (store != null) store.closeQuietly();
        super.onDestroy();
    }
}
