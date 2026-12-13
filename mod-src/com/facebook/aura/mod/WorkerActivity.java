package com.facebook.aura.mod;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Bundle;
import android.widget.TextView;

import java.security.MessageDigest;

/**
 * Cross-clone worker: the host room starts this exported activity inside the
 * target clone; it sends one agent turn through that clone's own Hatch session
 * (bridge) and returns the reply by activity-result AND a token-tagged broadcast
 * (broadcast works even when the host activity is paused under Muse's chat).
 * Callers are verified by signing-certificate SHA-256 (all our variants share one key).
 */
public class WorkerActivity extends Activity {

    public static final String EXTRA_TEXT = "prompt_text";
    public static final String EXTRA_HIDDEN = "hidden_prompt";
    public static final String EXTRA_AGENT = "agent_name";
    public static final String EXTRA_HOST_PKG = "host_pkg";
    public static final String EXTRA_TOKEN = "token";
    public static final String EXTRA_REPLY = "reply";
    public static final String EXTRA_ERROR = "error";
    public static final String EXTRA_AUTO = "auto_approved";
    public static final String ACTION_RESULT = "com.facebook.aura.mod.WORKER_RESULT";

    private static final String EXPECTED_SHA256 =
            "81cb053694671c392d73b5e6d659baeff13abd262efd9a3b0cc5ca3ab1b";

    private volatile boolean finished = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        TextView tv = Ui.body(this, "Agent berpikir…");
        tv.setTextColor(Ui.TEXT);
        tv.setBackground(Ui.gradientBg());
        int p = Ui.dp(this, 20);
        tv.setPadding(p, p, p, p);
        setContentView(tv);

        String agent = getIntent().getStringExtra(EXTRA_AGENT);
        if (agent != null) tv.setText("Agent " + agent + " sedang bicara lewat sesi Muse ini…");

        if (!isTrustedCaller()) {
            finishWith(null, "untrusted caller");
            return;
        }
        final String text = getIntent().getStringExtra(EXTRA_TEXT) == null
                ? "" : getIntent().getStringExtra(EXTRA_TEXT);
        final String hidden = getIntent().getStringExtra(EXTRA_HIDDEN);
        Thread t = new Thread(() -> {
            HatchBridge.Result res = HatchBridge.sendAndWait(
                    getApplicationContext(), text, hidden, 170_000L, () -> finished, true);
            runOnUiThread(() -> finishWith(res.reply, res.error, res.autoApproved));
        }, "worker-turn");
        t.start();
    }

    private boolean isTrustedCaller() {
        try {
            String caller = getCallingPackage();
            if (caller == null || caller.equals(getPackageName())) return true;
            return EXPECTED_SHA256.equals(certSha256(caller));
        } catch (Exception e) {
            return false;
        }
    }

    private String certSha256(String pkg) throws Exception {
        PackageManager pm = getPackageManager();
        PackageInfo info = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES);
        if (info.signingInfo == null) return "";
        Signature[] sigs = info.signingInfo.getApkContentsSigners();
        if (sigs == null || sigs.length == 0) return "";
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] digest = md.digest(sigs[0].toByteArray());
        StringBuilder sb = new StringBuilder();
        for (byte b : digest) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    private void finishWith(String reply, String error) {
        finishWith(reply, error, 0);
    }

    private void finishWith(String reply, String error, int autoApproved) {
        if (finished) return;
        finished = true;
        Intent result = new Intent();
        result.putExtra(EXTRA_REPLY, reply);
        result.putExtra(EXTRA_ERROR, error);
        result.putExtra(EXTRA_AUTO, autoApproved);
        String token = getIntent().getStringExtra(EXTRA_TOKEN);
        result.putExtra(EXTRA_TOKEN, token);
        String hostPkg = getIntent().getStringExtra(EXTRA_HOST_PKG);
        if (hostPkg != null && !hostPkg.isEmpty()) {
            Intent bc = new Intent(ACTION_RESULT);
            bc.setPackage(hostPkg);
            bc.putExtra(EXTRA_TOKEN, token);
            bc.putExtra(EXTRA_REPLY, reply);
            bc.putExtra(EXTRA_ERROR, error);
            bc.putExtra(EXTRA_AUTO, autoApproved);
            try { sendBroadcast(bc); } catch (Exception ignored) { }
        }
        setResult(error == null ? RESULT_OK : RESULT_CANCELED, result);
        finish();
    }
}
