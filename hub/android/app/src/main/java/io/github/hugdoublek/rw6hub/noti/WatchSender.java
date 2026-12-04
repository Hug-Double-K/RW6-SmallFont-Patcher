package io.github.hugdoublek.rw6hub.noti;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import io.github.hugdoublek.rw6hub.wear.MessageApi;
import io.github.hugdoublek.rw6hub.wear.Node;
import io.github.hugdoublek.rw6hub.wear.NodeApi;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 카드 이미지(Base64 PNG)를 조각내어 Mi Fitness 연결을 통해 워치 앱으로 보낸다.
 * 조각 형식: C + 종류(t 글 / j JPEG / p PNG) + 번호(3) + 개수(3) + 파일명(13자리 시각) + 데이터
 */
public final class WatchSender {
    private static final String TAG = "RW6Noti";
    private static final int CHUNK = 20000;

    public interface Result { void done(boolean ok, String msg); }

    // 여러 사진이 동시에 오면 서로 섞이지 않게 한 번에 하나씩 보낸다
    private static final java.util.ArrayDeque<Runnable> QUEUE = new java.util.ArrayDeque<>();
    private static boolean running = false;

    public static void send(Context ctx, String base64, Result cb) {
        send(ctx, base64, String.valueOf(System.currentTimeMillis()), cb);
    }

    /** stamp = 워치에서 쓰는 이름(13자리). 사진은 '먼저 보낸 글 알림'과 같은 이름으로 보내 자리를 바꿔 끼움 */
    public static void send(Context ctx, String base64, String stamp, Result cb) {
        Handler main = new Handler(Looper.getMainLooper());
        main.post(() -> {
            QUEUE.add(() -> {
                final int gen = ++GEN; // 60초 안전장치로 넘어가면 이전 건은 더 보내지 않음 (조각이 섞이지 않게)
                // 한 건이 끝나면 다음 건. 연결 문제로 답이 끝내 안 오더라도 60초 뒤엔 다음 건으로 (줄이 영영 막히지 않게)
                java.util.concurrent.atomic.AtomicBoolean fin = new java.util.concurrent.atomic.AtomicBoolean(false);
                Runnable next = () -> { running = false; pump(); };
                main.postDelayed(() -> {
                    if (!fin.compareAndSet(false, true)) return;
                    GEN++; // 이전 건 취소
                    if (cb != null) cb.done(false, "응답 없음 (60초) — 다음 알림으로 넘어감");
                    next.run();
                }, 60_000);
                sendWithRetry(ctx, base64, stamp, 0, gen, (ok, msg) -> {
                    if (!fin.compareAndSet(false, true)) return;
                    if (cb != null) cb.done(ok, msg);
                    main.post(next);
                });
            });
            pump();
        });
    }

    private static void pump() {
        if (running || QUEUE.isEmpty()) return;
        running = true;
        QUEUE.poll().run();
    }

    /** 지금 보내는 건의 번호. 다르면 이미 취소된 건 */
    private static volatile int GEN = 0;

    private static void sendWithRetry(Context ctx, String base64, String stamp, int attempt, int gen, Result cb) {
        if (gen != GEN) return;
        sendNow(ctx, base64, stamp, gen, (ok, msg) -> {
            if (!ok && attempt == 0) { // 한 번 더 시도
                new Handler(Looper.getMainLooper()).postDelayed(() -> sendWithRetry(ctx, base64, stamp, 1, gen, cb), 2000);
            } else {
                cb.done(ok, attempt > 0 && ok ? msg + " (재시도)" : msg);
            }
        });
    }

    /** 워치 앱이 "준비됨"을 알려오면 실행할 일 (없으면 null) */
    private static volatile Runnable readyWaiter = null;
    private static volatile boolean listening = false;
    private static String lastSetting = "";

    /** 마지막으로 워치에 잘 보낸 시각 (그 직후엔 워치 앱이 아직 켜져 있음) */
    private static volatile long lastOk = 0;
    /** 워치 앱을 연 직후 글 알림을 거듭 보내는 시점(ms). 워치는 같은 이름이면 한 번만 처리 */
    private static final long[] TEXT_RETRY = {200, 600, 1100, 1700, 2500, 3500, 5000, 6500, 8000, 9500};
    /** 사진은 조각이 많아 드물게: 앱이 뜰 시간 뒤 한 번, 확인이 없으면 몇 번 더 */
    private static final long[] IMG_RETRY = {1500, 7000, 12000};
    private static final java.util.Map<String, Runnable> ACK = new java.util.concurrent.ConcurrentHashMap<>();
    /** 워치가 확인 응답을 보낸 적이 있는지 (지원되는 걸 확인하면 중복 전송을 줄임) */
    private static volatile boolean ackSeen = false;
    /** 확인 결과를 기록에 남길 곳 (NotiListener가 설정) */
    static volatile Result ackLog = null;

    // 0.102: 알림이 워치에 닿기까지 걸린 시간 재기 (폰이 알림을 받은 때부터 ms) — 받음 확인 때 기록에 한 줄
    static volatile long postAt = 0, onAt = 0;
    public static void notePost(long post) { postAt = post; onAt = System.currentTimeMillis(); }
    private static final class Trace { long post, on, send, nodes, launch, launchOk, first; boolean text; }
    private static void logTrace(Context app, Trace t, String how) {
        if (t.on <= 0 || t.send - t.on > 30000) return;
        long b = t.on;
        java.util.function.LongFunction<String> f = v -> v > 0 ? String.valueOf(v - b) : "-";
        long ask = askAt >= t.launch && t.launch > 0 ? askAt : 0, rdy = readyAt >= t.launch && t.launch > 0 ? readyAt : 0;
        io.github.hugdoublek.rw6hub.WatchLink.get(app).log("알림 전달 시간(ms, " + (t.text ? "글" : "사진") + "): 폰 게시→받음 " + (t.post > 0 ? t.on - t.post : -1)
                + " / 보내기 시작 " + f.apply(t.send) + " / 워치 조회 " + f.apply(t.nodes) + " / 앱 열기 " + f.apply(t.launch)
                + " / 열기 확인 " + f.apply(t.launchOk) + " / 첫 전송 " + f.apply(t.first) + " / 상태 물음 " + f.apply(ask)
                + " / 준비 " + f.apply(rdy) + " / " + how + " " + (System.currentTimeMillis() - b));
    }

    private static void sendNow(Context ctx, String base64, String stamp, int gen, Result cb) {
        Context app = ctx.getApplicationContext();
        final Trace tr = new Trace();
        tr.post = postAt; tr.on = onAt; tr.send = System.currentTimeMillis(); tr.text = base64.startsWith("{");
        if (!listening) listen(app);
        NodeApi nodeApi = Wearable.getNodeApi(app);
        MessageApi msgApi = Wearable.getMessageApi(app);
        Handler main = new Handler(Looper.getMainLooper());

        List<byte[]> chunks = new ArrayList<>();
        // 설정(S + 진동 + 깨우기 + 글자크기)은 바뀌었을 때만 같이 보낸다
        Prefs p = new Prefs(app);
        // 폰 방해금지 중이면 진동·깨우기를 끄고 조용히(q=1) → 워치는 받기만 하고 바로 앱을 닫음
        String settingStr = settingStr(app);
        if (!settingStr.equals(lastSetting)) chunks.add(settingStr.getBytes(StandardCharsets.UTF_8));
        // 종류: 글(JSON) = t, 사진 JPEG = j, PNG = p
        boolean text = base64.startsWith("{");
        boolean jpeg = base64.startsWith("/9j/");
        int size = text ? 6000 : CHUNK;
        char kind = text ? 't' : jpeg ? 'j' : 'p';
        int count = Math.max(1, (base64.length() + size - 1) / size);
        if (count > 100) { report(cb, false, "내용이 너무 큽니다"); return; }
        for (int idx = 0; idx < count; idx++) {
            int start = idx * size, end = Math.min(start + size, base64.length());
            chunks.add(("C" + kind + String.format(Locale.US, "%03d%03d", idx, count) + stamp + base64.substring(start, end)).getBytes(StandardCharsets.UTF_8));
        }

        nodeApi.getConnectedNodes()
                .addOnSuccessListener(nodes -> {
                    if (nodes == null || nodes.isEmpty()) { report(cb, false, "연결된 워치 없음 (Mi Manager 첫 화면에서 연결 확인)"); return; }
                    Node node = nodes.get(0);
                    tr.nodes = System.currentTimeMillis();
                    java.util.concurrent.atomic.AtomicBoolean done = new java.util.concurrent.atomic.AtomicBoolean(false);
                    java.util.concurrent.atomic.AtomicBoolean acked = new java.util.concurrent.atomic.AtomicBoolean(false);
                    java.util.concurrent.atomic.AtomicReference<Runnable> mine = new java.util.concurrent.atomic.AtomicReference<>();
                    Result once = (ok, msg) -> {
                        if (!done.compareAndSet(false, true)) return;
                        if (readyWaiter == mine.get()) readyWaiter = null; // 다음 건이 기다리는 신호는 지우지 않음
                        if (ok) { lastOk = System.currentTimeMillis(); lastSetting = settingStr; }
                        report(cb, ok, msg);
                    };
                    // 워치가 "받았어(ack)"라고 답하면 더 보내지 않음
                    ACK.put(stamp, () -> {
                        if (!acked.compareAndSet(false, true)) return;
                        ackSeen = true;
                        logTrace(app, tr, "받음 확인");
                        once.done(true, "워치 수신 확인");
                        if (ackLog != null) ackLog.done(true, stamp);
                    });
                    // 한 번에 한 묶음만 보냄 (겹치면 워치에서 조각 순서가 섞임)
                    java.util.concurrent.atomic.AtomicBoolean inFlight = new java.util.concurrent.atomic.AtomicBoolean(false);
                    java.util.concurrent.atomic.AtomicInteger sentTimes = new java.util.concurrent.atomic.AtomicInteger(0);
                    java.util.concurrent.atomic.AtomicLong lastSend = new java.util.concurrent.atomic.AtomicLong(0);
                    Runnable sendAll = () -> {
                        if (gen != GEN || acked.get() || !inFlight.compareAndSet(false, true)) return;
                        // 사진은 확인 응답이 지원될 때만 다시 보냄 (아니면 같은 사진을 여러 번 보내 느려짐)
                        if (!text && sentTimes.get() > 0 && !ackSeen) { inFlight.set(false); return; }
                        // 0.110: 사진은 방금(4초 안) 보냈으면 다시 보내지 않음 (켜지는 순간 보낸 것과 겹치지 않게)
                        if (!text && System.currentTimeMillis() - lastSend.get() < 4000) { inFlight.set(false); return; }
                        lastSend.set(System.currentTimeMillis());
                        sentTimes.incrementAndGet();
                        if (tr.first == 0) tr.first = System.currentTimeMillis();
                        sendNext(msgApi, node.id, chunks, 0, (ok, m) -> {
                            inFlight.set(false);
                            if (ok && !ackSeen) once.done(true, m);
                            if (!ok && !text) once.done(false, m);
                        });
                    };
                    mine.set(sendAll);
                    readyWaiter = sendAll;
                    // 화면이 꺼져 있으면 워치 앱이 잠들어 있을 수 있어 매번 연다 (켜져 있으면 금방 끝남)
                    Runnable launch = () -> { if (gen == GEN && !acked.get()) nodeApi.launchWearApp(node.id, "/index"); };
                    // 방금 전(3초 안)에 워치가 받았다고 답했다면 앱이 아직 켜져 있음 → 앱 열기를 기다리지 않고 바로 보냄
                    // (사진 알림의 '사진 먼저 알림' 바로 뒤에 오는 사진이 1.5초 빨라짐)
                    if (ackSeen && System.currentTimeMillis() - lastOk < 3000) main.post(sendAll);
                    tr.launch = System.currentTimeMillis();
                    // 0.113: 워치 앱 6.2 부터는 알림 때문에 열 때 '/pages/arrive' 화면으로 엶 → 워치 앱이 직접 누른 것과 가려서,
                    // 직접 누를 때는 폰 답을 기다리지 않고 바로 목록을 띄움. 1.2초 안에 앱이 켜졌다는 물음도 받음 확인도 없으면
                    // 보통 주소로 다시 열고 실패를 셈 (3번 이어서 실패하면 그 뒤로는 안 씀)
                    final boolean arr = useArrive(app);
                    nodeApi.launchWearApp(node.id, arr ? "/pages/arrive" : "/index")
                            .addOnSuccessListener(v -> {
                                tr.launchOk = System.currentTimeMillis();
                                if (arr) main.postDelayed(() -> checkArrive(app, tr.launch, acked, launch), 1200);
                                long[] times = text ? TEXT_RETRY : IMG_RETRY;
                                for (long t : times) main.postDelayed(sendAll, t);
                                // 그래도 안 받으면 앱을 한 번 더 열고 계속
                                main.postDelayed(launch, text ? 4200 : 9000);
                                main.postDelayed(() -> {
                                    ACK.remove(stamp);
                                    if (!acked.get()) {
                                        once.done(true, ackSeen ? "워치 확인 없음 (못 받았을 수 있음)" : "전송함");
                                        if (ackSeen) relisten(app);
                                        if (ackLog != null && ackSeen) ackLog.done(false, stamp);
                                    }
                                }, text ? 11000 : 20000);
                            })
                            .addOnFailureListener(e -> { ACK.remove(stamp); once.done(false, "워치 앱 열기 실패: " + e.getMessage() + "\n(워치 앱 설치·워치 권한 확인)"); });
                })
                .addOnFailureListener(e -> report(cb, false, "워치 조회 실패: " + e.getMessage()));
    }

    /** 알림 도착용 화면 주소를 써도 되나: 워치 앱 6.2 이상이고 이어진 실패가 3번 미만 */
    static boolean useArrive(Context app) {
        Prefs p = new Prefs(app);
        return atLeast(p.watchVer(), 6.2) && p.arriveFail() < 3;
    }

    private static void checkArrive(Context app, long launched, java.util.concurrent.atomic.AtomicBoolean acked, Runnable relaunch) {
        Prefs p = new Prefs(app);
        io.github.hugdoublek.rw6hub.WatchLink link = io.github.hugdoublek.rw6hub.WatchLink.get(app);
        if (askAt >= launched) { // 앱이 새로 켜져 물어 옴 = 그 화면 주소로 열림
            if (p.arriveFail() != 0) p.setArriveFail(0);
            return;
        }
        if (acked.get()) return; // 앱이 살아 있어서 바로 받음 (실패 아님)
        int n = p.arriveFail() + 1;
        p.setArriveFail(n);
        link.log("알림 도착용 화면으로 열기: 1.2초 안에 반응 없음 → 보통 주소로 다시 엶 (" + n + "/3" + (n >= 3 ? ", 이제 안 씀" : "") + ")");
        relaunch.run();
    }

    /** 워치로 보내는 설정: S + 진동 + 깨우기 + 글자크기(2) + 조용히 + 화면 켜 두는 시간(0.1초 단위, 3) */
    private static String settingStr(Context app) {
        Prefs p = new Prefs(app);
        boolean quiet = quiet(app);
        return "S" + (p.vibrate() && !quiet ? "1" : "0") + (p.wake() && !quiet ? "1" : "0")
                + String.format("%02d", p.fontSize()) + (quiet ? "1" : "0")
                + String.format("%03d", p.wakeTenths())
                + (p.group() ? "1" : "0") // 같은 대화방 묶어 보기
                + String.format("%02d", p.maxSave()); // 워치가 보관할 최대 개수
    }

    // ---------- 못 보낸 알림 다시 보내기 ----------

    /** 이보다 오래된 알림은 다시 보내지 않음 (실시간성) */
    static final long KEEP_MS = 10 * 60 * 1000L;

    private static final class Pending {
        final String data, stamp; final long at; final Result cb;
        Pending(String d, String s, long a, Result c) { data = d; stamp = s; at = a; cb = c; }
    }
    /** 못 보낸 알림 (메인 스레드에서만 다룸) */
    private static final java.util.ArrayList<Pending> PENDING = new java.util.ArrayList<>();
    private static boolean retryArmed = false;
    private static Context appCtx;

    /**
     * 알림 보내기. 실패하면(워치가 멀어짐, Mi Fitness 재시작 등) 들고 있다가 다시 연결되는 대로 보냄.
     * 처음 받은 지 10분이 지난 알림은 버림.
     */
    public static void sendKeep(Context ctx, String data, String stamp, Result cb) {
        sendKeep(ctx.getApplicationContext(), data, stamp, System.currentTimeMillis(), cb);
    }

    private static void sendKeep(Context app, String data, String stamp, long at, Result cb) {
        appCtx = app;
        send(app, data, stamp, (ok, msg) -> {
            Prefs p = new Prefs(app);
            if (ok) {
                p.setLastOkAt(System.currentTimeMillis());
                if (cb != null) cb.done(true, msg);
                new Handler(Looper.getMainLooper()).post(() -> {
                    // 사진이 갔으면 같은 자리의 '사진' 글 알림은 다시 보낼 필요 없음 (사진을 덮어 버림)
                    if (!data.startsWith("{")) PENDING.removeIf(q -> q.stamp.equals(stamp));
                    kick(); // 연결이 살아났으니 밀린 것도 바로
                });
            } else {
                p.setLastFailAt(System.currentTimeMillis());
                boolean keep = System.currentTimeMillis() - at < KEEP_MS;
                if (cb != null) cb.done(false, msg + (keep ? " → 다시 연결되면 보냄" : ""));
                if (keep) new Handler(Looper.getMainLooper()).post(() -> hold(new Pending(data, stamp, at, cb)));
            }
        });
    }

    private static void hold(Pending p) {
        boolean img = !p.data.startsWith("{");
        // 같은 이름: 사진이 오면 그 자리의 '사진' 글은 빼고 사진을 들고 있음. 같은 종류가 이미 있으면 그대로
        if (img) PENDING.removeIf(q -> q.stamp.equals(p.stamp) && q.data.startsWith("{"));
        for (Pending q : PENDING) if (q.stamp.equals(p.stamp)) return;
        PENDING.add(p);
        arm(20_000);
    }

    private static void arm(long ms) {
        if (retryArmed || PENDING.isEmpty()) return;
        retryArmed = true;
        new Handler(Looper.getMainLooper()).postDelayed(() -> { retryArmed = false; retry(); }, ms);
    }

    /** 밀린 알림이 있으면 곧바로 다시 시도 (워치가 응답했거나 다른 알림이 잘 갔을 때) */
    /** 워치페이스(용두·말풍선)가 시켜서 앱을 연 시각 — 앱이 준비됐다고 할 때까지 걸린 시간을 기록하려고 */
    public static volatile long launchAt = 0;

    static volatile long askAt, readyAt;

    /** 워치 앱에 '보낼 알림 없음'(N)을 보냄 → 워치 앱이 기다리지 않고 바로 목록을 띄움. 워치가 받았다고 할 때까지 걸린 시간을 기록. */
    private static void sendNone(Context app, String nodeId, String when) {
        final long t0 = System.currentTimeMillis();
        final io.github.hugdoublek.rw6hub.WatchLink link = io.github.hugdoublek.rw6hub.WatchLink.get(app);
        try {
            Wearable.getMessageApi(app).sendMessage(nodeId, "N".getBytes(StandardCharsets.UTF_8))
                    .addOnSuccessListener(v -> link.log("워치 앱 " + when + ": '없음' 답 보냄 → 워치가 받음 " + (System.currentTimeMillis() - t0) + "ms"))
                    .addOnFailureListener(e -> link.log("워치 앱 " + when + ": '없음' 답 실패 - " + e.getMessage()));
        } catch (Exception e) { link.log("워치 앱 " + when + ": '없음' 답 오류 - " + e); }
    }

    /** 워치 앱이 막 켜져 폰 앱 상태를 물었을 때: 보낼 것이 없으면 준비 신호를 기다리지 않고 미리 '없음'을 답함. */
    static void onAsked(Context app, String nodeId) {
        askAt = System.currentTimeMillis();
        String ver = new Prefs(app).watchVer();
        if (readyWaiter != null || !PENDING.isEmpty()) {
            // 알림을 띄우려고 연 것 → '곧 알림이 감'(A)을 미리 알려 워치 앱이 목록을 띄우지 않고 기다리게 함 (워치 앱 5.1부터 알아들음)
            if (atLeast(ver, 5.1)) {
                final long t0 = System.currentTimeMillis();
                final io.github.hugdoublek.rw6hub.WatchLink link = io.github.hugdoublek.rw6hub.WatchLink.get(app);
                try {
                    Wearable.getMessageApi(app).sendMessage(nodeId, "A".getBytes(StandardCharsets.UTF_8))
                            .addOnSuccessListener(v -> link.log("워치 앱 상태 물음 받음: '곧 알림' 답 보냄 → 워치가 받음 " + (System.currentTimeMillis() - t0) + "ms"));
                } catch (Exception ignored) {}
            }
            // 0.110: 앱이 켜지는 순간 내용도 바로 보냄 — 워치가 받아 두었다가 앱이 받을 준비가 되면 바로 넘겨 줌
            // (예전엔 정해 둔 때(글 0.2·0.6·1.1초, 사진 1.5초 뒤)까지 기다렸고, 사진은 그때 못 받으면 7초 뒤였음)
            Runnable r = readyWaiter;
            if (r != null) new Handler(Looper.getMainLooper()).post(r);
            return;
        }
        if (!atLeast(ver, 4.8)) return;
        sendNone(app, nodeId, "상태 물음 받음");
    }

    private static boolean atLeast(String version, double min) {
        try { return Double.parseDouble(version.trim()) >= min - 1e-9; } catch (Exception e) { return false; }
    }

    static void kick() {
        if (PENDING.isEmpty() || retrying) return;
        new Handler(Looper.getMainLooper()).postDelayed(WatchSender::retry, 300);
    }

    private static boolean retrying = false;

    private static void retry() {
        if (retrying || PENDING.isEmpty() || appCtx == null) return;
        final Context app = appCtx;
        long now = System.currentTimeMillis();
        java.util.Iterator<Pending> it = PENDING.iterator();
        while (it.hasNext()) {
            Pending p = it.next();
            if (now - p.at >= KEEP_MS) {
                it.remove();
                new Prefs(app).addHistory(NotiListener.now() + " ⌛ 10분 넘게 못 보내 버림 (" + p.stamp.substring(7) + ")");
            }
        }
        if (PENDING.isEmpty()) return;
        retrying = true;
        Wearable.getNodeApi(app).getConnectedNodes()
                .addOnSuccessListener(nodes -> {
                    retrying = false;
                    if (nodes == null || nodes.isEmpty()) { arm(20_000); return; }
                    // 오래된 것부터 다시 보냄 (실패하면 sendKeep이 다시 들고 있음)
                    java.util.ArrayList<Pending> all = new java.util.ArrayList<>(PENDING);
                    PENDING.clear();
                    all.sort((a, b) -> Long.compare(a.at, b.at));
                    new Prefs(app).addHistory(NotiListener.now() + " ↻ 워치 다시 연결됨 → 밀린 알림 " + all.size() + "개 보냄");
                    for (Pending p : all) sendKeep(app, p.data, p.stamp, p.at, p.cb);
                })
                .addOnFailureListener(e -> { retrying = false; arm(20_000); });
    }

    /** 밀린 알림 수 (점검 화면용) */
    static int pendingCount() { return PENDING.size(); }

    /** 워치 알림 목록(알림 센터)에 한 줄 띄운다. 워치 앱과 연결된 알림이라 누르면 워치 앱이 열린다 */
    /** 폰이 방해금지(모든 알림 허용이 아닌 상태)이고 설정이 켜져 있으면 true */
    public static boolean quiet(Context ctx) {
        if (!new Prefs(ctx).followDnd()) return false;
        try {
            android.app.NotificationManager nm = (android.app.NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            int f = nm.getCurrentInterruptionFilter();
            return f == android.app.NotificationManager.INTERRUPTION_FILTER_PRIORITY
                    || f == android.app.NotificationManager.INTERRUPTION_FILTER_NONE
                    || f == android.app.NotificationManager.INTERRUPTION_FILTER_ALARMS;
        } catch (Throwable t) { return false; }
    }

    /** 워치 기본 알림 센터에 알림 하나를 그 앱의 이름으로 올린다 (화면을 아래로 내리면 보이는 목록). */
    public static boolean notifyNative(Context ctx, String pkg, String appName, String title, String body) {
        try {
            String b = plain(body);
            if (b.length() > 200) b = b.substring(0, 200) + "..";
            return io.github.hugdoublek.rw6hub.QuickApps.get(ctx.getApplicationContext())
                    .notify(pkg == null || pkg.isEmpty() ? Wearable.WATCH_PACKAGE : pkg, appName, plain(title), b);
        } catch (Throwable t) { return false; }
    }

    /** 워치 글꼴이 못 그리는 그림 문자(두 칸짜리 글자)를 빼고 줄바꿈을 빈칸으로 */
    private static String plain(String s) {
        if (s == null) return "";
        return s.replaceAll("[\\uD800-\\uDFFF]", "").replaceAll("\\s+", " ").trim();
    }

    public static void notify(Context ctx, String title, String message) {
        Context app = ctx.getApplicationContext();
        Wearable.getNodeApi(app).getConnectedNodes().addOnSuccessListener(nodes -> {
            if (nodes == null || nodes.isEmpty()) return;
            Wearable.getNotifyApi(app).sendNotify(nodes.get(0).id, title, message)
                    .addOnSuccessListener(st -> Log.d(TAG, "notify ok"))
                    .addOnFailureListener(e -> new Prefs(app).addHistory(NotiListener.now() + " 워치 알림 목록 표시 실패: " + e.getMessage()));
        });
    }

    /** 워치 앱이 보내는 개수 정보를 받는다 ({"n":개수} 또는 {"del":1}) */
    private static volatile long lastRelisten = 0;

    /** 워치의 답이 안 들리면 듣기를 새로 등록 (30초에 한 번까지). 기존 등록을 먼저 지워 답이 두 번 들리지 않게 */
    private static void relisten(Context app) {
        long now = System.currentTimeMillis();
        if (now - lastRelisten < 30_000) return;
        lastRelisten = now;
        Wearable.getNodeApi(app).getConnectedNodes().addOnSuccessListener(nodes -> {
            if (nodes == null || nodes.isEmpty()) { listening = false; return; }
            java.util.concurrent.atomic.AtomicBoolean once = new java.util.concurrent.atomic.AtomicBoolean(false);
            Runnable add = () -> { if (once.compareAndSet(false, true)) listen(app); };
            Wearable.getMessageApi(app).removeListener(nodes.get(0).id)
                    .addOnSuccessListener(v -> add.run())
                    .addOnFailureListener(e -> add.run());
            new Handler(Looper.getMainLooper()).postDelayed(add, 2000);
        }).addOnFailureListener(e -> listening = false);
    }

    public static void listen(Context ctx) {
        Context app = ctx.getApplicationContext();
        listening = true;
        Wearable.getNodeApi(app).getConnectedNodes().addOnFailureListener(e -> listening = false).addOnSuccessListener(nodes -> {
            // 워치가 아직 연결 안 됐으면 다음 전송 때 다시 등록 (예전엔 한 번 실패하면 앱을 다시 켤 때까지 답을 못 들음)
            if (nodes == null || nodes.isEmpty()) { listening = false; return; }
            final String nodeId = nodes.get(0).id;
            io.github.hugdoublek.rw6hub.QuickApps.get(app).setAskListener(Wearable.WATCH_PACKAGE,
                    prim -> android.os.AsyncTask.THREAD_POOL_EXECUTOR.execute(() -> onAsked(app, nodeId)));
            Wearable.getMessageApi(app).addListener(nodeId, (id, data) -> {
                String s = new String(data, StandardCharsets.UTF_8);
                // (0.91) 시간 보고를 '받음 확인'보다 먼저 가려냄: 보고 글 안의 packageName 에 ack 라는 글자가 들어 있어 확인으로 잘못 읽혔음
                if (s.contains("\"lc\"")) { // 5.9 시험: 워치 앱이 뒤로 갔다가 다시 보임 = 앱이 살아 있었음
                    java.util.regex.Matcher lm = java.util.regex.Pattern.compile("\"lc\"\\s*:\\s*\"([^\"]*)\"").matcher(s);
                    if (lm.find()) io.github.hugdoublek.rw6hub.WatchLink.get(app).log("워치 알림 앱 " + lm.group(1));
                    return;
                }
                if (s.contains("\"tm\"")) { // 워치 앱이 켜지는 데 걸린 시간(4.9부터): 스크립트 시작부터 화면 준비·폰 답·목록 그림까지 ms
                    java.util.regex.Matcher tm = java.util.regex.Pattern.compile("\"tm\"\\s*:\\s*\"([^\"]*)\"").matcher(s);
                    if (tm.find()) {
                        long now = System.currentTimeMillis();
                        String extra = "";
                        if (askAt > 0 && now - askAt < 20000) extra += " / 상태 물음 뒤 " + (now - askAt) + "ms";
                        if (readyAt > 0 && now - readyAt < 20000) extra += " / 준비 신호 뒤 " + (now - readyAt) + "ms";
                        io.github.hugdoublek.rw6hub.WatchLink.get(app).log("워치 앱 켜짐 시간(ms): " + tm.group(1) + extra);
                        // 이 줄에 from= 이 있으면 워치 앱은 5.2 이상 (준비 신호가 늦거나 안 와도 버전을 알 수 있게)
                        if (tm.group(1).contains(" from=")) { Prefs vp2 = new Prefs(app); if (!atLeast(vp2.watchVer(), 5.2)) vp2.setWatchVer("5.2"); }
                    }
                    return;
                }
                if (s.contains("\"dt\"")) { // 5.7: 워치 읽기 화면 열기 시간
                    java.util.regex.Matcher dm = java.util.regex.Pattern.compile("\"dt\"\\s*:\\s*\"([^\"]*)\"").matcher(s);
                    if (dm.find()) io.github.hugdoublek.rw6hub.WatchLink.get(app).log("워치 읽기 화면 열기(ms, 누른 때부터): " + dm.group(1) + "  [종류,시작,화면 준비,내용,그린 뒤,조각 수,도착]");
                    return;
                }
                if (s.contains("ack")) { // 워치가 이 이름을 받았다고 확인
                    java.util.regex.Matcher am = java.util.regex.Pattern.compile("\\d{13}").matcher(s);
                    if (am.find()) { Runnable r = ACK.remove(am.group()); if (r != null) new Handler(Looper.getMainLooper()).post(r); }
                    return;
                }
                if (s.contains("ready")) { // 워치 앱 준비됨 → 기다리던 전송 시작
                    long la = launchAt;
                    if (la > 0) {
                        launchAt = 0;
                        long took = System.currentTimeMillis() - la;
                        if (took < 15000) io.github.hugdoublek.rw6hub.WatchLink.get(app).log("RW6 알림 열기: 보낸 뒤 " + took + "ms 만에 앱이 준비됨");
                    }
                    Runnable r = readyWaiter;
                    java.util.regex.Matcher vm = java.util.regex.Pattern.compile("\"v\"\\s*:\\s*\"([^\"]*)\"").matcher(s);
                    // 보낼 알림이 하나도 없으면 바로 "N"(없음)이라고 답함 → 워치 앱이 0.7초 기다리지 않고 곧바로 목록을 띄움 (워치 앱 4.8부터 알아들음)
                    readyAt = System.currentTimeMillis();
                    String ver = vm.find() ? vm.group(1) : "";
                    int pend = PENDING.size();
                    String why = r != null ? "기다리던 전송 있음" : pend > 0 ? "밀린 알림 " + pend + "개" : !atLeast(ver, 4.8) ? "워치 앱 버전 '" + ver + "'" : null;
                    String since = askAt > 0 && readyAt - askAt < 20000 ? " (상태 물음 뒤 " + (readyAt - askAt) + "ms)" : "";
                    if (why == null) sendNone(app, nodeId, "준비 신호 받음" + since);
                    else io.github.hugdoublek.rw6hub.WatchLink.get(app).log("워치 앱 준비 신호 받음" + since + ": '없음' 답 안 보냄 - " + why);
                    vm.reset();
                    if (r != null) new Handler(Looper.getMainLooper()).post(r);
                    else new Handler(Looper.getMainLooper()).post(WatchSender::kick); // 워치를 직접 열었으면 밀린 알림도
                    if (vm.find() && !vm.group(1).isEmpty()) { Prefs vp = new Prefs(app); if (!vm.group(1).equals(vp.watchVer())) vp.setWatchVer(vm.group(1)); }
                    return;
                }
                if (s.contains("need")) { // 워치 앱에 설정이 없음(워치 앱을 새로 깐 직후) → 설정을 바로 다시 보냄
                    new Handler(Looper.getMainLooper()).post(() -> {
                        lastSetting = "";
                        final String st = settingStr(app);
                        Wearable.getMessageApi(app).sendMessage(nodeId, st.getBytes(StandardCharsets.UTF_8))
                                .addOnSuccessListener(v -> lastSetting = st);
                    });
                    return;
                }
                Prefs p = new Prefs(app);
                if (s.contains("del")) { p.setUnread(p.unread() - 1); return; }
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\d+").matcher(s);
                if (m.find()) p.setUnread(Integer.parseInt(m.group()));
            }).addOnFailureListener(e -> listening = false);
        });
    }

    /** 조각을 순서대로 하나씩 보낸다 */
    private static void sendNext(MessageApi api, String nodeId, List<byte[]> chunks, int i, Result cb) {
        if (i >= chunks.size()) { report(cb, true, "전송 완료 (" + chunks.size() + "조각)"); return; }
        api.sendMessage(nodeId, chunks.get(i))
                .addOnSuccessListener(v -> sendNext(api, nodeId, chunks, i + 1, cb))
                .addOnFailureListener(e -> report(cb, false, "전송 실패 " + (i + 1) + "/" + chunks.size() + ": " + e.getMessage()));
    }

    private static void report(Result cb, boolean ok, String msg) {
        Log.d(TAG, msg);
        if (cb != null) new Handler(Looper.getMainLooper()).post(() -> cb.done(ok, msg));
    }
}
