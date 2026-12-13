package com.facebook.aura.mod;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import java.util.concurrent.CountDownLatch;

/** Top-level receiver for WorkerActivity results (static state, one room at a time). */
public class WorkerReceiver extends BroadcastReceiver {

    public static volatile String expectedToken;
    public static volatile CountDownLatch latch;
    public static volatile String reply;
    public static volatile String error;
    public static volatile int autoApproved;

    @Override
    public void onReceive(Context ctx, Intent intent) {
        String tok = intent.getStringExtra(WorkerActivity.EXTRA_TOKEN);
        if (tok == null || !tok.equals(expectedToken)) return;
        reply = intent.getStringExtra(WorkerActivity.EXTRA_REPLY);
        error = intent.getStringExtra(WorkerActivity.EXTRA_ERROR);
        autoApproved = intent.getIntExtra(WorkerActivity.EXTRA_AUTO, 0);
        CountDownLatch l = latch;
        if (l != null) l.countDown();
    }
}
