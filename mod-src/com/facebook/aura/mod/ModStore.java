package com.facebook.aura.mod;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.List;

/** Storage for the injected room: 5 account targets (Muse installs), agents, rooms, messages. */
public class ModStore extends SQLiteOpenHelper {

    public static final int MAX_TARGETS = 5;
    // Original package (com.facebook.aura) is intentionally excluded:
    // the native bridge only exists inside modded clones.
    public static final String[] DEFAULT_PKGS = {
            "com.facebook.aura.clone",
            "com.facebook.aura.clone1",
            "com.facebook.aura.clone2",
            "com.facebook.aura.clone3",
            "com.facebook.aura.clone4",
    };
    public static final String[] DEFAULT_LABELS = {
            "Muse clone (host)", "Muse clone 1", "Muse clone 2", "Muse clone 3", "Muse clone 4",
    };

    public static class Target {
        public int idx; // 1..5
        public String label = "";
        public String pkg = "";
    }

    public static class Agent {
        public long id = 0;
        public String name = "";
        public String task = "";
        public int targetIdx = 1;
    }

    public static class Room {
        public long id = 0;
        public String title = "";
        public String mainTask = "";
        public int maxRounds = 3;
        public String mode = "pilot"; // auto | pilot
        public long moderatorId = 0;
        public String status = "draft"; // draft | live | mod | done
        public int nextIdx = 0;
        public int curRound = 1;
        public long forcedId = 0;
        public int awaitingPilot = 0;
        public int turnApproved = 0;
        public long created = 0;
    }

    public static class Msg {
        public long id;
        public int seq;
        public String speaker = "";
        public String kind = "agent"; // pilot | agent | moderator | system
        public String body = "";
        public long ts = 0;
    }

    public ModStore(Context ctx) {
        super(ctx, "aura_mod_room.db", null, 2);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE targets(idx INTEGER PRIMARY KEY, label TEXT, pkg TEXT)");
        db.execSQL("CREATE TABLE agents(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT, task TEXT, target_idx INTEGER)");
        db.execSQL("CREATE TABLE rooms(id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT, main_task TEXT,"
                + " max_rounds INTEGER, mode TEXT, moderator_id INTEGER, status TEXT,"
                + " next_idx INTEGER, cur_round INTEGER, forced_id INTEGER, awaiting_pilot INTEGER,"
                + " turn_approved INTEGER, created INTEGER)");
        db.execSQL("CREATE TABLE room_members(room_id INTEGER, agent_id INTEGER, ord INTEGER,"
                + " PRIMARY KEY(room_id, agent_id))");
        db.execSQL("CREATE TABLE messages(id INTEGER PRIMARY KEY AUTOINCREMENT, room_id INTEGER, seq INTEGER,"
                + " speaker TEXT, kind TEXT, body TEXT, ts INTEGER)");
        db.execSQL("CREATE INDEX idx_mod_msg_room ON messages(room_id, seq)");
        for (int i = 1; i <= MAX_TARGETS; i++) {
            ContentValues v = new ContentValues();
            v.put("idx", i);
            v.put("label", DEFAULT_LABELS[i - 1]);
            v.put("pkg", DEFAULT_PKGS[i - 1]);
            db.insert("targets", null, v);
        }
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldV, int newV) {
        if (oldV < 2) {
            // Drop the original Muse package from targets; shift clone slots up by prefix remap.
            // Positions (idx) are preserved: old1 orig->clone, old2 clone->clone1, ... old5 clone3->clone4.
            db.execSQL("UPDATE targets SET pkg='__old_' || pkg");
            db.execSQL("UPDATE targets SET pkg=CASE pkg"
                    + " WHEN '__old_com.facebook.aura' THEN 'com.facebook.aura.clone'"
                    + " WHEN '__old_com.facebook.aura.clone' THEN 'com.facebook.aura.clone1'"
                    + " WHEN '__old_com.facebook.aura.clone1' THEN 'com.facebook.aura.clone2'"
                    + " WHEN '__old_com.facebook.aura.clone2' THEN 'com.facebook.aura.clone3'"
                    + " WHEN '__old_com.facebook.aura.clone3' THEN 'com.facebook.aura.clone4'"
                    + " ELSE pkg END");
        }
    }

    // ---- targets ----

    public List<Target> targets() {
        List<Target> out = new ArrayList<>();
        Cursor c = getReadableDatabase().query("targets", null, null, null, null, null, "idx");
        while (c.moveToNext()) {
            Target t = new Target();
            t.idx = c.getInt(c.getColumnIndexOrThrow("idx"));
            t.label = c.getString(c.getColumnIndexOrThrow("label"));
            t.pkg = c.getString(c.getColumnIndexOrThrow("pkg"));
            if (t.label == null) t.label = "";
            if (t.pkg == null) t.pkg = "";
            out.add(t);
        }
        c.close();
        while (out.size() < MAX_TARGETS) {
            Target t = new Target();
            t.idx = out.size() + 1;
            t.pkg = DEFAULT_PKGS[t.idx - 1];
            t.label = DEFAULT_LABELS[t.idx - 1];
            out.add(t);
        }
        return out;
    }

    public Target target(int idx) {
        for (Target t : targets()) if (t.idx == idx) return t;
        return null;
    }

    public void saveTarget(int idx, String label, String pkg) {
        ContentValues v = new ContentValues();
        v.put("label", label);
        v.put("pkg", pkg);
        getWritableDatabase().update("targets", v, "idx=?", new String[]{String.valueOf(idx)});
    }

    // ---- agents ----

    private Agent readAgent(Cursor c) {
        Agent a = new Agent();
        a.id = c.getLong(c.getColumnIndexOrThrow("id"));
        a.name = c.getString(c.getColumnIndexOrThrow("name"));
        a.task = c.getString(c.getColumnIndexOrThrow("task"));
        a.targetIdx = c.getInt(c.getColumnIndexOrThrow("target_idx"));
        if (a.name == null) a.name = "";
        if (a.task == null) a.task = "";
        return a;
    }

    public List<Agent> agents() {
        List<Agent> out = new ArrayList<>();
        Cursor c = getReadableDatabase().query("agents", null, null, null, null, null, "id");
        while (c.moveToNext()) out.add(readAgent(c));
        c.close();
        return out;
    }

    public Agent agent(long id) {
        if (id <= 0) return null;
        Cursor c = getReadableDatabase().query("agents", null, "id=?",
                new String[]{String.valueOf(id)}, null, null, null);
        Agent a = null;
        if (c.moveToFirst()) a = readAgent(c);
        c.close();
        return a;
    }

    public long saveAgent(Agent a) {
        ContentValues v = new ContentValues();
        v.put("name", a.name);
        v.put("task", a.task);
        v.put("target_idx", a.targetIdx);
        SQLiteDatabase db = getWritableDatabase();
        if (a.id > 0) {
            db.update("agents", v, "id=?", new String[]{String.valueOf(a.id)});
            return a.id;
        }
        a.id = db.insert("agents", null, v);
        return a.id;
    }

    public void deleteAgent(long id) {
        getWritableDatabase().delete("agents", "id=?", new String[]{String.valueOf(id)});
    }

    // ---- rooms ----

    private Room readRoom(Cursor c) {
        Room r = new Room();
        r.id = c.getLong(c.getColumnIndexOrThrow("id"));
        r.title = c.getString(c.getColumnIndexOrThrow("title"));
        r.mainTask = c.getString(c.getColumnIndexOrThrow("main_task"));
        r.maxRounds = c.getInt(c.getColumnIndexOrThrow("max_rounds"));
        r.mode = c.getString(c.getColumnIndexOrThrow("mode"));
        r.moderatorId = c.getLong(c.getColumnIndexOrThrow("moderator_id"));
        r.status = c.getString(c.getColumnIndexOrThrow("status"));
        r.nextIdx = c.getInt(c.getColumnIndexOrThrow("next_idx"));
        r.curRound = c.getInt(c.getColumnIndexOrThrow("cur_round"));
        r.forcedId = c.getLong(c.getColumnIndexOrThrow("forced_id"));
        r.awaitingPilot = c.getInt(c.getColumnIndexOrThrow("awaiting_pilot"));
        r.turnApproved = c.getInt(c.getColumnIndexOrThrow("turn_approved"));
        r.created = c.getLong(c.getColumnIndexOrThrow("created"));
        if (r.title == null) r.title = "";
        if (r.mainTask == null) r.mainTask = "";
        if (r.mode == null) r.mode = "pilot";
        if (r.status == null) r.status = "draft";
        if (r.curRound < 1) r.curRound = 1;
        return r;
    }

    public List<Room> rooms() {
        List<Room> out = new ArrayList<>();
        Cursor c = getReadableDatabase().query("rooms", null, null, null, null, null, "id DESC");
        while (c.moveToNext()) out.add(readRoom(c));
        c.close();
        return out;
    }

    public Room room(long id) {
        Cursor c = getReadableDatabase().query("rooms", null, "id=?",
                new String[]{String.valueOf(id)}, null, null, null);
        Room r = null;
        if (c.moveToFirst()) r = readRoom(c);
        c.close();
        return r;
    }

    public long createRoom(Room r, List<Long> memberAgentIds) {
        r.status = "draft";
        r.nextIdx = 0;
        r.curRound = 1;
        r.forcedId = 0;
        r.awaitingPilot = 0;
        r.turnApproved = 0;
        r.created = System.currentTimeMillis();
        ContentValues v = roomValues(r);
        SQLiteDatabase db = getWritableDatabase();
        r.id = db.insert("rooms", null, v);
        int ord = 0;
        for (long aid : memberAgentIds) {
            ContentValues m = new ContentValues();
            m.put("room_id", r.id);
            m.put("agent_id", aid);
            m.put("ord", ord++);
            db.insert("room_members", null, m);
        }
        return r.id;
    }

    private ContentValues roomValues(Room r) {
        ContentValues v = new ContentValues();
        v.put("title", r.title);
        v.put("main_task", r.mainTask);
        v.put("max_rounds", r.maxRounds);
        v.put("mode", r.mode);
        v.put("moderator_id", r.moderatorId);
        v.put("status", r.status);
        v.put("next_idx", r.nextIdx);
        v.put("cur_round", r.curRound);
        v.put("forced_id", r.forcedId);
        v.put("awaiting_pilot", r.awaitingPilot);
        v.put("turn_approved", r.turnApproved);
        v.put("created", r.created);
        return v;
    }

    /** Persist full room state (called after every relay action). */
    public void saveRoom(Room r) {
        getWritableDatabase().update("rooms", roomValues(r), "id=?",
                new String[]{String.valueOf(r.id)});
    }

    public List<Agent> members(long roomId) {
        List<Agent> out = new ArrayList<>();
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT a.* FROM agents a JOIN room_members m ON m.agent_id=a.id"
                        + " WHERE m.room_id=? ORDER BY m.ord", new String[]{String.valueOf(roomId)});
        while (c.moveToNext()) out.add(readAgent(c));
        c.close();
        return out;
    }

    // ---- messages ----

    public long addMessage(long roomId, String speaker, String kind, String body) {
        SQLiteDatabase db = getWritableDatabase();
        Cursor c = db.rawQuery("SELECT COALESCE(MAX(seq),0)+1 FROM messages WHERE room_id=?",
                new String[]{String.valueOf(roomId)});
        int seq = 1;
        if (c.moveToFirst()) seq = c.getInt(0);
        c.close();
        ContentValues v = new ContentValues();
        v.put("room_id", roomId);
        v.put("seq", seq);
        v.put("speaker", speaker);
        v.put("kind", kind);
        v.put("body", body);
        v.put("ts", System.currentTimeMillis());
        return db.insert("messages", null, v);
    }

    public List<Msg> messages(long roomId) {
        List<Msg> out = new ArrayList<>();
        Cursor c = getReadableDatabase().query("messages", null, "room_id=?",
                new String[]{String.valueOf(roomId)}, null, null, "seq");
        while (c.moveToNext()) {
            Msg m = new Msg();
            m.id = c.getLong(c.getColumnIndexOrThrow("id"));
            m.seq = c.getInt(c.getColumnIndexOrThrow("seq"));
            m.speaker = c.getString(c.getColumnIndexOrThrow("speaker"));
            m.kind = c.getString(c.getColumnIndexOrThrow("kind"));
            m.body = c.getString(c.getColumnIndexOrThrow("body"));
            m.ts = c.getLong(c.getColumnIndexOrThrow("ts"));
            if (m.speaker == null) m.speaker = "";
            if (m.kind == null) m.kind = "agent";
            if (m.body == null) m.body = "";
            out.add(m);
        }
        c.close();
        return out;
    }

    public int agentCount() { return agents().size(); }

    public int roomCount() { return rooms().size(); }

    public void closeQuietly() {
        try { close(); } catch (Exception ignored) { }
    }
}
