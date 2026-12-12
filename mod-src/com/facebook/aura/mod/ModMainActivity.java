package com.facebook.aura.mod;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Injected launcher hub ("Muse Room") inside the modded aura APK. */
public class ModMainActivity extends Activity {

    private ModStore store;
    private TextView readyText;
    private TextView countsText;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new ModStore(this);
        requestNotifPermission();

        LinearLayout root = Ui.screen(this);
        root.addView(Ui.title(this, "Muse Room"));
        root.addView(Ui.dim(this, "Mod di dalam Muse asli — maks 5 akun (install), agent room relay dibantu pilot."));
        Ui.space(this, root, 8);

        LinearLayout readyCard = Ui.card(this);
        readyCard.addView(Ui.body(this, "SETUP AWAL"));
        readyText = Ui.body(this, "");
        readyCard.addView(readyText);
        countsText = Ui.dim(this, "");
        readyCard.addView(countsText);
        root.addView(readyCard);

        Button targets = Ui.primary(this, "Target Akun Muse (5 install)");
        targets.setOnClickListener(v -> startActivity(new Intent(this, TargetActivity.class)));
        root.addView(targets);

        Button agents = Ui.primary(this, "Agent");
        agents.setOnClickListener(v -> startActivity(new Intent(this, ModAgentActivity.class)));
        root.addView(agents);

        Button rooms = Ui.primary(this, "Room Relay");
        rooms.setOnClickListener(v -> startActivity(new Intent(this, ModRoomListActivity.class)));
        root.addView(rooms);

        Button perm = Ui.ghost(this, "Izinkan Notifikasi");
        perm.setOnClickListener(v -> requestNotifPermission());
        root.addView(perm);

        root.addView(Ui.dim(this, "Alur relay: login tiap install Muse -> buat agent (pilih target) "
                + "-> buat room -> di room, salin prompt & buka Muse agent tsb, tempel reply balik ke room. "
                + "Lu pilotnya: Perintah Utama, skip, paksa bicara, simpulkan."));
        setContentView(Ui.scrollWith(this, root));
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        boolean notif = notifGranted();
        int installed = 0;
        for (ModStore.Target t : store.targets()) {
            if (MuseLauncher.isInstalled(this, t.pkg)) installed++;
        }
        int agents = store.agentCount();
        int rooms = store.roomCount();
        int done = (notif ? 1 : 0) + (installed >= 1 ? 1 : 0) + (agents >= 1 ? 1 : 0) + (rooms >= 1 ? 1 : 0);
        int pct = done * 100 / 4;
        StringBuilder sb = new StringBuilder();
        sb.append(pct).append("% lengkap\n");
        sb.append(notif ? "✓" : "○").append(" Izin notifikasi\n");
        sb.append(installed >= 1 ? "✓" : "○").append(" Install Muse terdeteksi (").append(installed).append("/5)\n");
        sb.append(agents >= 1 ? "✓" : "○").append(" Agent dibuat (").append(agents).append(")\n");
        sb.append(rooms >= 1 ? "✓" : "○").append(" Room dibuat (").append(rooms).append(")");
        readyText.setText(sb.toString());
        readyText.setTextColor(done == 4 ? Ui.GOOD : Ui.TEXT);
        countsText.setText("Install terdeteksi " + installed + "/5 • Agent " + agents + " • Room " + rooms);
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
