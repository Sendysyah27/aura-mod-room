package com.facebook.aura.mod;

import android.content.Context;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/**
 * In-process bridge to Muse's own Hatch stack (reflection only, no compile-time
 * dependency on aura classes):
 *   AuraUserSessionStore.INSTANCE.getCurrentUserSession()
 *   -> HatchPrimaryConversationRepository.Companion.getInstance(ctx, userSession).repository
 *   -> HatchConversationRepository.sendMessage(HatchSendMessage, null)
 *   -> poll conversationState for the AGENT reply.
 * All class/field/method names verified by jadx decompilation of the original APK.
 */
public final class HatchBridge {

    public static final class Result {
        public String reply = null;
        public String error = null;
        public String requestId = null;
        public int autoApproved = 0;
    }

    public static final class PilotMsg {
        public long seq;
        public String text = "";
    }

    private static Object cachedUserSession;
    private static Object cachedRepo;
    private static Object cachedPermRepo;
    private static Object cachedPermSession;

    /** When true, room auto-approve prefers the connector's persistent grant option. */
    public static volatile boolean preferAlwaysAllow = false;

    private HatchBridge() { }

    // ---------- reflection helpers ----------

    private static Method findMethod(Class<?> cls, String name, Object... args) {
        Method fallback = null;
        for (Method m : cls.getMethods()) {
            if (!m.getName().equals(name)) continue;
            Class<?>[] pts = m.getParameterTypes();
            if (pts.length != args.length) continue;
            boolean ok = true;
            boolean exact = true;
            for (int i = 0; i < pts.length; i++) {
                Object a = args[i];
                if (a == null) {
                    if (pts[i].isPrimitive()) { ok = false; break; }
                    exact = false;
                    continue;
                }
                Class<?> at = a.getClass();
                if (!wrap(pts[i]).isAssignableFrom(at)) { ok = false; break; }
                if (wrap(pts[i]) != at) exact = false;
            }
            if (!ok) continue;
            if (exact) return m;
            if (fallback == null) fallback = m;
        }
        return fallback;
    }

    private static Class<?> wrap(Class<?> c) {
        if (!c.isPrimitive()) return c;
        if (c == boolean.class) return Boolean.class;
        if (c == int.class) return Integer.class;
        if (c == long.class) return Long.class;
        if (c == double.class) return Double.class;
        if (c == float.class) return Float.class;
        if (c == short.class) return Short.class;
        if (c == byte.class) return Byte.class;
        if (c == char.class) return Character.class;
        return c;
    }

    private static Object call(Object target, String name, Object... args) throws Exception {
        Method m = findMethod(target.getClass(), name, args);
        if (m == null) throw new NoSuchMethodException(name + " on " + target.getClass().getName());
        return m.invoke(target, args);
    }

    private static Object fieldVal(Object target, String name) throws Exception {
        Field f = target.getClass().getField(name);
        return f.get(target);
    }

    private static String enumName(Object v) {
        if (v == null) return "";
        try {
            Method m = findMethod(v.getClass(), "name");
            if (m != null) return String.valueOf(m.invoke(v));
        } catch (Exception ignored) { }
        return String.valueOf(v);
    }

    private static String causeMsg(Throwable e) {
        Throwable c = e;
        while (c.getCause() != null && c.getCause() != c) c = c.getCause();
        return c.getClass().getSimpleName() + ": " + String.valueOf(c.getMessage());
    }

    // ---------- repository access ----------

    private static Object currentUserSession(Context ctx) throws Exception {
        Class<?> storeCls = Class.forName("com.facebook.aura.auth.store.AuraUserSessionStore");
        Object store = storeCls.getField("INSTANCE").get(null);
        Object userSession = call(store, "getCurrentUserSession");
        if (userSession == null) {
            throw new IllegalStateException("Belum ada sesi user — login dulu di Muse clone ini");
        }
        return userSession;
    }

    public static synchronized Object repository(Context ctx) throws Exception {
        Object userSession = currentUserSession(ctx);
        if (userSession == cachedUserSession && cachedRepo != null) return cachedRepo;

        Class<?> repoCls = Class.forName("com.facebook.aura.conversation.repo.HatchPrimaryConversationRepository");
        Object companion = repoCls.getField("Companion").get(null);
        Object holder = call(companion, "getInstance", ctx.getApplicationContext(), userSession);
        Object repo = call(holder, "getRepository");
        if (repo == null) throw new IllegalStateException("Hatch repository null");
        cachedUserSession = userSession;
        cachedRepo = repo;
        return repo;
    }

    private static Object conversationState(Object repo) throws Exception {
        Object flow = fieldVal(repo, "conversationState");
        return call(flow, "getValue");
    }

    @SuppressWarnings("unchecked")
    private static List<Object> stateMessages(Object state) throws Exception {
        Object v = fieldVal(state, "messages");
        if (v instanceof List) return (List<Object>) v;
        return new ArrayList<>();
    }

    private static long seqOf(Object msg) {
        try {
            Object s = fieldVal(msg, "seq");
            return s instanceof Number ? ((Number) s).longValue() : -1L;
        } catch (Exception e) {
            return -1L;
        }
    }

    private static String roleOf(Object msg) {
        try {
            return enumName(fieldVal(msg, "role"));
        } catch (Exception e) {
            return "";
        }
    }

    private static String strField(Object msg, String name) {
        try {
            Object v = fieldVal(msg, name);
            return v == null ? "" : String.valueOf(v);
        } catch (Exception e) {
            return "";
        }
    }

    private static boolean boolField(Object msg, String name) {
        try {
            Object v = fieldVal(msg, name);
            return v instanceof Boolean && (Boolean) v;
        } catch (Exception e) {
            return false;
        }
    }

    /** Max seq among USER messages currently in the primary Hatch session (-1 on error). */
    public static long maxUserSeq(Context ctx) {
        try {
            Object repo = repository(ctx);
            long max = -1;
            for (Object m : stateMessages(conversationState(repo))) {
                if ("USER".equals(roleOf(m))) max = Math.max(max, seqOf(m));
            }
            return max;
        } catch (Exception e) {
            return -1;
        }
    }

    /**
     * New pilot-typed USER messages in the native Muse session
     * (seq > lastSeq, requestId not sent by the orchestrator itself).
     */
    public static List<PilotMsg> scanPilotMessages(Context ctx, java.util.Set<String> ownIds, long lastSeq) {
        List<PilotMsg> out = new ArrayList<>();
        try {
            Object repo = repository(ctx);
            for (Object m : stateMessages(conversationState(repo))) {
                if (!"USER".equals(roleOf(m))) continue;
                long s = seqOf(m);
                if (s < 0 || s <= lastSeq) continue;
                String req = strField(m, "requestId");
                if (ownIds != null && ownIds.contains(req)) continue;
                String text = strField(m, "content").trim();
                if (text.isEmpty()) continue;
                PilotMsg pm = new PilotMsg();
                pm.seq = s;
                pm.text = text;
                out.add(pm);
            }
        } catch (Exception ignored) { }
        out.sort((a, b) -> Long.compare(a.seq, b.seq));
        return out;
    }

    // ---------- auto-approve (room scope only) ----------

    private static synchronized Object permissionsRepository(Context ctx) throws Exception {
        Object userSession = currentUserSession(ctx);
        if (userSession == cachedPermSession && cachedPermRepo != null) return cachedPermRepo;
        Class<?> cls = Class.forName("com.facebook.aura.gateway.HatchAgentPermissionsRepository");
        Object companion = cls.getField("Companion").get(null);
        Object repo = call(companion, "getInstance", userSession);
        cachedPermSession = userSession;
        cachedPermRepo = repo;
        return repo;
    }

    private static String primarySessionId(Context ctx) {
        try {
            Object userSession = currentUserSession(ctx);
            Class<?> cls = Class.forName("com.facebook.aura.conversation.repo.HatchPrimarySessionRepository");
            Object companion = cls.getField("Companion").get(null);
            Object holder = call(companion, "getInstance", userSession);
            Object flow = call(holder, "getPrimarySessionId");
            Object v = call(flow, "getValue");
            return v == null ? "" : String.valueOf(v);
        } catch (Throwable e) {
            return "";
        }
    }

    private static java.util.Set<String> pendingApprovalIds(Context ctx) {
        java.util.Set<String> ids = new java.util.HashSet<>();
        try {
            Object repo = permissionsRepository(ctx);
            Object flow = call(repo, "getPendingApprovals");
            Object v = call(flow, "getValue");
            if (v instanceof List) {
                for (Object a : (List<Object>) v) ids.add(strField(a, "approvalId"));
            }
        } catch (Throwable ignored) { }
        return ids;
    }

    /** Invokes a Kotlin suspend function reflectively using a proxy Continuation. */
    private static Object invokeSuspend(Object target, String name, Object... args) throws Exception {
        Method m = null;
        for (Method cand : target.getClass().getMethods()) {
            if (!cand.getName().equals(name)) continue;
            if (cand.getParameterCount() != args.length + 1) continue;
            Class<?>[] pts = cand.getParameterTypes();
            boolean ok = true;
            for (int i = 0; i < args.length; i++) {
                Object a = args[i];
                if (a == null) {
                    if (pts[i].isPrimitive()) { ok = false; break; }
                    continue;
                }
                if (!wrap(pts[i]).isAssignableFrom(a.getClass())) { ok = false; break; }
            }
            if (ok) { m = cand; break; }
        }
        if (m == null) throw new NoSuchMethodException(name);
        Class<?> contType = m.getParameterTypes()[args.length];
        final Object[] holder = new Object[1];
        final Throwable[] err = new Throwable[1];
        final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        java.lang.reflect.InvocationHandler handler = (proxy, method, a) -> {
            String mn = method.getName();
            if ("resumeWith".equals(mn)) {
                Object arg = a != null && a.length > 0 ? a[0] : null;
                if (arg != null && arg.getClass().getSimpleName().contains("Failure")) {
                    try {
                        Field f = arg.getClass().getDeclaredField("exception");
                        f.setAccessible(true);
                        err[0] = (Throwable) f.get(arg);
                    } catch (Throwable e) {
                        err[0] = e;
                    }
                } else {
                    holder[0] = arg;
                }
                latch.countDown();
                return null;
            }
            if ("getContext".equals(mn)) {
                try {
                    Class<?> ctxType = method.getReturnType();
                    Field inst = ctxType.getField("INSTANCE");
                    return inst.get(null);
                } catch (Throwable ignored) {
                    return null;
                }
            }
            if ("toString".equals(mn)) return "ModBridgeContinuation";
            Class<?> rt = method.getReturnType();
            if (rt == boolean.class) return false;
            if (rt == int.class) return 0;
            if (rt == long.class) return 0L;
            return null;
        };
        Object cont = java.lang.reflect.Proxy.newProxyInstance(
                target.getClass().getClassLoader(), new Class<?>[]{contType}, handler);
        Object[] full = new Object[args.length + 1];
        System.arraycopy(args, 0, full, 0, args.length);
        full[args.length] = cont;
        Object r = m.invoke(target, full);
        if (r != null && "COROUTINE_SUSPENDED".equals(String.valueOf(r))) {
            if (!latch.await(30, java.util.concurrent.TimeUnit.SECONDS)) {
                throw new IllegalStateException("suspend timeout");
            }
        }
        if (err[0] != null) {
            throw err[0] instanceof Exception ? (Exception) err[0] : new RuntimeException(err[0]);
        }
        return holder[0] != null ? holder[0] : r;
    }

    /**
     * Decides newly-appeared pending approvals that belong to this session's
     * primary thread, mirroring the UI decision call:
     * decideApproval(id, option.kind, option.alwaysScope, reason, true, messageRevision, cont)
     * Prefers an approve option without always-scope (one-time) over a persistent grant.
     * Returns how many were decided in this call.
     */
    private static int tryAutoApproveNew(Context ctx, java.util.Set<String> baselineIds,
                                         java.util.Set<String> decidedIds) {
        int n = 0;
        try {
            Object repo = permissionsRepository(ctx);
            Object flow = call(repo, "getPendingApprovals");
            Object v = call(flow, "getValue");
            if (!(v instanceof List)) return 0;
            String primary = primarySessionId(ctx);
            for (Object ap : (List<Object>) v) {
                String id = strField(ap, "approvalId");
                if (id.isEmpty() || baselineIds.contains(id) || decidedIds.contains(id)) continue;
                String threadId = strField(ap, "threadId");
                if (!threadId.isEmpty() && !primary.isEmpty() && !threadId.equals(primary)) continue;
                Object optsObj = fieldVal(ap, "decisionOptions");
                if (!(optsObj instanceof List)) continue;
                List<Object> opts = (List<Object>) optsObj;
                Object chosen = null;
                Object fallback = null;
                for (Object o : opts) {
                    String kind = strField(o, "kind").toLowerCase();
                    String scope = strField(o, "alwaysScope");
                    boolean approveKind = kind.contains("approve") || kind.contains("allow")
                            || kind.contains("once");
                    if (!approveKind) continue;
                    if (preferAlwaysAllow) {
                        if (!scope.isEmpty()) { chosen = o; break; }
                        if (fallback == null) fallback = o;
                    } else {
                        if (scope.isEmpty()) { chosen = o; break; }
                        if (fallback == null) fallback = o;
                    }
                }
                if (chosen == null) chosen = fallback;
                if (chosen == null && !opts.isEmpty()) chosen = opts.get(0);
                if (chosen == null) continue;
                String kind = strField(chosen, "kind");
                String sc = strField(chosen, "alwaysScope");
                Object rev = null;
                try { rev = fieldVal(ap, "messageRevision"); } catch (Exception ignored) { }
                invokeSuspend(repo, "decideApproval", id, kind, sc.isEmpty() ? null : sc,
                        "Disetujui otomatis oleh pilot room", Boolean.TRUE, rev);
                decidedIds.add(id);
                n++;
            }
        } catch (Throwable ignored) { }
        return n;
    }

    // ---------- send + await reply ----------

    private static Object buildSendMessage(String text, String requestId, String hiddenPrompt) throws Exception {
        Class<?> cls = Class.forName("com.facebook.aura.model.HatchSendMessage");
        Class<?> pdi = Class.forName("com.facebook.aura.model.PendingDiscussionItem");
        Class<?> ra = Class.forName("com.facebook.aura.model.ReplyAttribution");
        Class<?> origin = Class.forName("com.facebook.aura.model.HatchMessageOrigin");
        Constructor<?> ctor = cls.getConstructor(
                String.class, String.class, pdi, List.class, List.class, ra,
                Map.class, Map.class, String.class, boolean.class, String.class,
                Map.class, origin);
        return ctor.newInstance(
                text, requestId, null, new ArrayList<>(), new ArrayList<>(), null,
                null, null, hiddenPrompt, false, null, new HashMap<>(), null);
    }

    /**
     * Sends one turn through the app's own Hatch repository and waits for the
     * AGENT reply. Returns Result with either reply or error set.
     */
    public static Result sendAndWait(Context ctx, String text, String hiddenPrompt,
                                     long timeoutMs, BooleanSupplier stopCheck) {
        return sendAndWait(ctx, text, hiddenPrompt, timeoutMs, stopCheck, false);
    }

    public static Result sendAndWait(Context ctx, String text, String hiddenPrompt,
                                     long timeoutMs, BooleanSupplier stopCheck, boolean autoApprove) {
        Result out = new Result();
        try {
            Object repo = repository(ctx);
            String requestId = UUID.randomUUID().toString();
            out.requestId = requestId;

            long baselineSeq = -1;
            try {
                for (Object m : stateMessages(conversationState(repo))) {
                    baselineSeq = Math.max(baselineSeq, seqOf(m));
                }
            } catch (Exception ignored) { }

            java.util.Set<String> baselinePending = autoApprove
                    ? pendingApprovalIds(ctx) : new java.util.HashSet<>();
            java.util.Set<String> decidedPending = new java.util.HashSet<>();

            Object msg = buildSendMessage(text, requestId, hiddenPrompt);
            call(repo, "sendMessage", msg, null);

            long deadline = System.currentTimeMillis() + timeoutMs;
            String lastText = null;
            int stable = 0;
            while (System.currentTimeMillis() < deadline) {
                if (stopCheck != null && stopCheck.getAsBoolean()) {
                    out.error = "dihentikan pilot";
                    return out;
                }
                if (autoApprove) {
                    out.autoApproved += tryAutoApproveNew(ctx, baselinePending, decidedPending);
                }
                Object state = conversationState(repo);
                String streaming = "";
                try {
                    streaming = enumName(fieldVal(state, "streamingState"));
                } catch (Exception ignored) { }

                String candidate = null;
                boolean candidateIsOurs = false;
                String sendError = "";
                for (Object m : stateMessages(state)) {
                    String role = roleOf(m);
                    String req = strField(m, "requestId");
                    if ("USER".equals(role)) {
                        if (requestId.equals(req)) {
                            String err = strField(m, "sendErrorMessage");
                            if (!err.trim().isEmpty()) sendError = err.trim();
                        }
                        continue;
                    }
                    if (!"AGENT".equals(role)) continue;
                    String content = strField(m, "content").trim();
                    if (content.isEmpty() || boolField(m, "isPending")) continue;
                    boolean ours = requestId.equals(req);
                    long s = seqOf(m);
                    if (!ours && s >= 0 && baselineSeq >= 0 && s <= baselineSeq) continue;
                    if (candidate == null || ours) {
                        candidate = content;
                        candidateIsOurs = ours;
                    }
                }
                if (!sendError.isEmpty()) {
                    out.error = "Muse gagal mengirim: " + sendError;
                    return out;
                }
                if (candidate != null) {
                    if (candidate.equals(lastText)) stable++;
                    else { lastText = candidate; stable = 0; }
                    if (candidateIsOurs || "Done".equals(streaming)) {
                        if (stable >= 1 || candidateIsOurs) {
                            out.reply = candidate;
                            return out;
                        }
                    }
                }
                try {
                    Thread.sleep(1500);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    out.error = "terinterupsi";
                    return out;
                }
            }
            out.error = "Balasan Muse tidak datang dalam " + (timeoutMs / 1000)
                    + " detik (gateway/sesi?). Coba Lanjut untuk retry, atau pakai mode Relay.";
            return out;
        } catch (Throwable e) {
            out.error = "Bridge Hatch gagal: " + causeMsg(e);
            return out;
        }
    }
}
