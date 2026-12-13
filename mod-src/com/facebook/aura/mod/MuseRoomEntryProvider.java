package com.facebook.aura.mod;

import android.app.Activity;
import android.content.Intent;

import com.facebook.aura.navigation.AuraNavEntryProvider;

import java.lang.reflect.Method;
import java.util.Collections;

/**
 * Registers the native Muse Room destination in Muse's Compose nav graph
 * (invoked from the patched provider registry LX/801;->A0Z case 0x7f).
 * The destination content launches the mod hub activity once per entry
 * (throttled), using the last resumed activity tracked by ModInitProvider.
 */
public final class MuseRoomEntryProvider implements AuraNavEntryProvider {

    public static final MuseRoomEntryProvider INSTANCE = new MuseRoomEntryProvider();

    private static volatile long lastLaunchMs = 0;

    private MuseRoomEntryProvider() { }

    @Override
    public void provideEntry(X.C5rn builder) {
        try {
            Object c9uG = reflectC9uG(MuseRoomScreenKey.class);
            builder.A00(
                    key -> "muse_room",
                    key -> Collections.emptyMap(),
                    (key, composer, changed) -> {
                        launchOnce();
                        return null;
                    },
                    (X.C9uG) c9uG);
        } catch (Throwable ignored) { }
    }

    private static Object reflectC9uG(Class<?> cls) throws Exception {
        try {
            Class<?> c3cG = Class.forName("X.C3cG");
            Method m = c3cG.getMethod("A0x", Class.class);
            return m.invoke(null, cls);
        } catch (Throwable e) {
            return new X.C9uG<>();
        }
    }

    private static void launchOnce() {
        long now = System.currentTimeMillis();
        if (now - lastLaunchMs < 3000) return;
        lastLaunchMs = now;
        try {
            Activity a = ModInitProvider.lastActivity();
            if (a == null) return;
            Intent i = new Intent(a, ModMainActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            a.startActivity(i);
        } catch (Throwable ignored) { }
    }
}
