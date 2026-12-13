package com.facebook.aura.mod;

import com.facebook.aura.navigation.AuraNavKey;

/** Nav destination key for the Muse Room hub inside Muse's own Compose nav graph. */
public final class MuseRoomScreenKey implements AuraNavKey {

    public static final MuseRoomScreenKey INSTANCE = new MuseRoomScreenKey();

    private MuseRoomScreenKey() { }

    @Override
    public String toString() {
        return "MuseRoomScreenKey";
    }
}
