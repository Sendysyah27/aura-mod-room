package com.facebook.aura.mod;

import android.app.Activity;
import android.os.Bundle;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/** The 5 Muse account installs (packages) that agents can be relayed to. */
public class TargetActivity extends Activity {

    private ModStore store;
    private LinearLayout list;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new ModStore(this);
        LinearLayout root = Ui.screen(this);
        root.setBackground(Ui.gradientBg());
        root.addView(Ui.title(this, "Target Akun Muse (maks 5)"));
        root.addView(Ui.dim(this, "Tiap target = satu install Muse (asli / clone / clone1..clone3) dengan login-nya sendiri. "
                + "Relay room membuka Muse pada package ini."));
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        root.addView(list);
        setContentView(Ui.scrollWith(this, root));
    }

    @Override
    protected void onResume() {
        super.onResume();
        rebuild();
    }

    private void rebuild() {
        list.removeAllViews();
        for (ModStore.Target t : store.targets()) {
            boolean installed = MuseLauncher.isInstalled(this, t.pkg);
            LinearLayout card = Ui.card(this);
            TextView head = Ui.body(this, "Target " + t.idx + " — " + t.label);
            head.setTextColor(installed ? Ui.GOOD : Ui.TEXT);
            card.addView(head);
            card.addView(Ui.dim(this, installed ? "✓ Terinstall: " + t.pkg : "○ Belum terinstall: " + t.pkg));

            EditText label = Ui.field(this, "Nama target (bebas)", false);
            label.setText(t.label);
            card.addView(label);
            EditText pkg = Ui.field(this, "Package Muse (mis. com.facebook.aura.clone1)", false);
            pkg.setText(t.pkg);
            card.addView(pkg);

            Button save = Ui.ghost(this, "Simpan Target " + t.idx);
            save.setOnClickListener(v -> {
                store.saveTarget(t.idx,
                        label.getText().toString().trim(),
                        pkg.getText().toString().trim());
                Toast.makeText(this, "Target " + t.idx + " disimpan", Toast.LENGTH_SHORT).show();
                rebuild();
            });
            card.addView(save);

            Button open = Ui.primary(this, "Buka Muse Target " + t.idx);
            open.setOnClickListener(v -> {
                store.saveTarget(t.idx,
                        label.getText().toString().trim(),
                        pkg.getText().toString().trim());
                String err = MuseLauncher.openMuse(this, pkg.getText().toString().trim());
                if (err != null) Toast.makeText(this, err, Toast.LENGTH_LONG).show();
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
