package io.github.hugdoublek.rw6hub;

import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TreeMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 건강 데이터 (Mi Fitness가 하던 일). 1단계:
 *  - 실시간 값: 8/45 시작 · 8/46 끝 · 8/47 워치가 주기적으로 보냄 (걸음·칼로리·심박·서 있기)
 *  - 기록 파일: 8/1(오늘)·8/2(지난 것)로 파일 번호(7바이트) 목록을 받고, 8/3으로 하나씩 요청하면
 *    채널 5로 [전체 조각 수 LE16 | 조각 번호 LE16 | 내용]이 옴. 모은 내용 = 파일 번호 7B + 0 + 본문 + CRC32.
 *  - 받은 파일은 그대로 저장만 하고, 워치에 '받았음'(8/5)은 보내지 않는다 → 워치에서 지워지지 않아
 *    해석이 틀려도 다시 받을 수 있고 Mi Fitness도 나중에 그대로 가져갈 수 있다.
 * 형식은 공개된 Gadgetbridge 문서·동작을 참고해 새로 작성 (코드 복사 아님).
 */
public final class Health {

    public interface Listener { void onHealthChanged(); }

    private static Health inst;
    public static synchronized Health get(Context c) {
        if (inst == null) inst = new Health(c.getApplicationContext());
        return inst;
    }

    private static final int TYPE = 8;
    private static final int ID_TODAY = 1, ID_PAST = 2, ID_REQUEST = 3, ID_LIVE_START = 45, ID_LIVE_STOP = 46, ID_LIVE = 47;
    private static final int F_HEALTH = 10;
    private static final int CH_ACTIVITY = 5;

    private final Context app;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();

    // 실시간
    public volatile int steps = -1, calories = -1, heartRate = -1, standing = -1;
    public volatile long liveAt = 0;
    private boolean liveWanted = false;

    // 기록 받기
    private final ArrayDeque<byte[]> queue = new ArrayDeque<>();
    private boolean syncing = false, pastAsked = false, pastGot = false;
    private byte[] current;
    private ByteArrayOutputStream buf = new ByteArrayOutputStream();
    private int total = 0, done = 0, saved = 0, skipped = 0, failed = 0;
    private volatile String status = "";

    private Health(Context c) {
        app = c;
        h.postDelayed(autoTick, 20_000);
    }

    // ------------------------------------------------------------------ 자동 받기

    /** 자동으로 받는 주기(분). 0 = 끔. 기본 60 */
    public int autoMinutes() { return app.getSharedPreferences("hub", Context.MODE_PRIVATE).getInt("healthAutoMin", 60); }
    public void setAutoMinutes(int m) { app.getSharedPreferences("hub", Context.MODE_PRIVATE).edit().putInt("healthAutoMin", m).apply(); changed(); }
    public long lastSyncAt() { return app.getSharedPreferences("hub", Context.MODE_PRIVATE).getLong("healthSyncAt", 0); }

    // 20초마다 확인: 연결돼 있고, 정한 주기가 지났으면 기록을 받는다
    private final Runnable autoTick = new Runnable() {
        @Override public void run() {
            try {
                int m = autoMinutes();
                if (m > 0 && !syncing && WatchLink.get(app).isReady()
                        && System.currentTimeMillis() - lastSyncAt() >= m * 60_000L - 5_000L) sync();
            } catch (RuntimeException ignored) {}
            h.postDelayed(this, 20_000);
        }
    };

    public void addListener(Listener l) { listeners.addIfAbsent(l); }
    public void removeListener(Listener l) { listeners.remove(l); }
    private void changed() { for (Listener l : listeners) { try { l.onHealthChanged(); } catch (RuntimeException ignored) {} } }
    private void log(String s) { WatchLink.get(app).log("건강: " + s); }
    public String status() { return status; }
    public boolean isSyncing() { return syncing; }

    // ------------------------------------------------------------------ 실시간

    public void startLive() {
        liveWanted = true;
        WatchLink.get(app).send(new Pb.W().varint(1, TYPE).varint(2, ID_LIVE_START));
    }

    public void stopLive() {
        if (!liveWanted) return;
        liveWanted = false;
        WatchLink.get(app).send(new Pb.W().varint(1, TYPE).varint(2, ID_LIVE_STOP));
    }

    // ------------------------------------------------------------------ 워치에서 온 것

    /** WatchLink가 type 8 메시지를 넘겨줌 (연결 스레드) */
    public void onPacket(int id, List<Pb.Field> p) {
        final List<Pb.Field> health = Pb.sub(p, F_HEALTH);
        if (id == ID_LIVE) {
            List<Pb.Field> s = health == null ? null : Pb.sub(health, 39);
            if (s == null) return;
            steps = num(s, 1, steps); calories = num(s, 2, calories); heartRate = num(s, 4, heartRate); standing = num(s, 6, standing);
            liveAt = System.currentTimeMillis();
            if (!liveWanted) WatchLink.get(app).send(new Pb.W().varint(1, TYPE).varint(2, ID_LIVE_STOP));
            h.post(this::changed);
            return;
        }
        if (id == ID_TODAY || id == ID_PAST) {
            Pb.Field f = health == null ? null : Pb.find(health, 2);
            final byte[] ids = f == null || f.bytes == null ? new byte[0] : f.bytes;
            final int which = id;
            h.post(() -> onList(which, ids));
        }
    }

    private static int num(List<Pb.Field> l, int n, int old) {
        Pb.Field f = Pb.find(l, n);
        return f == null ? old : (int) f.varint;
    }

    /** WatchLink가 채널 5 데이터를 넘겨줌 (연결 스레드, 이미 복호화됨) */
    public void onChunk(byte[] body) {
        final byte[] b = body.clone();
        h.post(() -> addChunk(b));
    }

    // ------------------------------------------------------------------ 기록 받기 (메인 스레드)

    public void sync() {
        if (syncing) return;
        if (!WatchLink.get(app).isReady()) { status = "워치가 연결돼 있지 않아요"; changed(); return; }
        syncing = true; pastAsked = false; pastGot = false; queue.clear(); current = null;
        total = done = saved = skipped = failed = 0;
        status = "기록 목록을 받는 중…"; changed();
        log("기록 동기화 시작");
        WatchLink.get(app).send(new Pb.W().varint(1, TYPE).varint(2, ID_TODAY)
                .msg(F_HEALTH, new Pb.W().msg(5, new Pb.W().varint(1, 0))));
        h.removeCallbacks(listTimeout);
        h.postDelayed(listTimeout, 10_000);
    }

    private final Runnable listTimeout = () -> {
        if (!syncing) return;
        if (!pastAsked) { askPast(); return; }
        pastGot = true;
        if (current != null) return;
        if (total == 0) finish("워치가 기록 목록을 보내지 않았어요"); else next();
    };

    private void askPast() {
        pastAsked = true;
        WatchLink.get(app).send(new Pb.W().varint(1, TYPE).varint(2, ID_PAST));
        h.removeCallbacks(listTimeout);
        h.postDelayed(listTimeout, 10_000);
    }

    private void onList(int which, byte[] ids) {
        if (!syncing) return;
        int n = 0;
        for (int i = 0; i + 7 <= ids.length; i += 7) {
            byte[] id = Arrays.copyOfRange(ids, i, i + 7);
            if (FileId.ts(id) == 0 && id[5] == 0) continue;
            boolean dup = false;
            for (byte[] q : queue) if (Arrays.equals(q, id)) { dup = true; break; }
            if (!dup) { queue.add(id); n++; }
        }
        total += n;
        log((which == ID_TODAY ? "오늘" : "지난") + " 기록 파일 " + n + "개");
        if (which == ID_PAST) { pastGot = true; h.removeCallbacks(listTimeout); }
        else if (!pastAsked) askPast();
        if (current == null) next();
    }

    private final Runnable fileTimeout = () -> {
        if (current == null) return;
        log("응답 없음: " + FileId.label(current));
        failed++; done++;
        next();
    };

    private void next() {
        h.removeCallbacks(fileTimeout);
        buf = new ByteArrayOutputStream();
        while (true) {
            current = queue.poll();
            if (current == null) {
                if (!pastGot) { status = "지난 기록 목록을 기다리는 중…"; changed(); return; }   // 목록이 오면 onList가 다시 부름
                finish(null);
                return;
            }
            if (isComplete(current)) { skipped++; done++; continue; }
            break;
        }
        status = "받는 중 " + (done + 1) + "/" + total + " · " + FileId.label(current);
        changed();
        WatchLink.get(app).send(new Pb.W().varint(1, TYPE).varint(2, ID_REQUEST)
                .msg(F_HEALTH, new Pb.W().bytes(2, current)));
        h.postDelayed(fileTimeout, 8_000);
    }

    private void addChunk(byte[] c) {
        if (c.length < 4) return;
        int tot = (c[0] & 0xff) | (c[1] & 0xff) << 8, num = (c[2] & 0xff) | (c[3] & 0xff) << 8;
        if (num == 1) buf = new ByteArrayOutputStream();
        buf.write(c, 4, c.length - 4);
        h.removeCallbacks(fileTimeout);
        if (num != tot) { if (current != null) h.postDelayed(fileTimeout, 8_000); return; }
        byte[] data = buf.toByteArray();
        buf = new ByteArrayOutputStream();
        if (data.length >= 13) {
            CRC32 crc = new CRC32();
            crc.update(data, 0, data.length - 4);
            long want = (data[data.length - 4] & 0xffL) | (data[data.length - 3] & 0xffL) << 8
                    | (data[data.length - 2] & 0xffL) << 16 | (data[data.length - 1] & 0xffL) << 24;
            if (crc.getValue() == want) {
                byte[] id = Arrays.copyOfRange(data, 0, 7);
                try {
                    File f = fileFor(id);
                    try (FileOutputStream o = new FileOutputStream(f)) { o.write(data); }
                    saved++;
                } catch (Exception e) { failed++; log("저장 실패: " + e); }
            } else { failed++; log("내용 검사(CRC) 불일치: " + (current == null ? "?" : FileId.label(current))); }
        } else failed++;
        if (current != null) { done++; next(); }
    }

    private void finish(String err) {
        h.removeCallbacks(fileTimeout); h.removeCallbacks(listTimeout);
        syncing = false; current = null;
        status = err != null ? err
                : "끝 · 새로 받음 " + saved + " · 이미 있음 " + skipped + (failed > 0 ? " · 실패 " + failed : "");
        log("기록 동기화 " + status);
        app.getSharedPreferences("hub", Context.MODE_PRIVATE).edit().putLong("healthSyncAt", System.currentTimeMillis()).apply();
        changed();
        if (err == null) new Thread(() -> { try { if (compact(System.currentTimeMillis()) > 0) h.post(this::changed); } catch (Throwable t) { log("기록 정리 실패: " + t); } }, "health-pack").start();
    }

    // ------------------------------------------------------------------ 정리 (0.105)
    // 워치는 동기화할 때마다 '지난번 이후' 조각을 새 파일로 주므로 하루에 100개 넘게 쌓인다.
    // 다 받은(더 바뀌지 않는) 파일 중 3일 이상 지난 것은 날짜별 묶음 health/pack/YYYY-MM-DD.zip 에 그대로(바이트 그대로) 넣고 낱개 파일은 지운다.
    // 지우는 것은 없음 — 묶음 안에 원본이 그대로 남고, 읽기·내보내기는 묶음 안도 같이 읽는다.

    private final Object packLock = new Object();
    private java.util.Set<String> packedNames;

    public File packDir() {
        File d = new File(app.getFilesDir(), "health/pack");
        d.mkdirs();
        return d;
    }

    /** 묶음에 들어 있는 파일 이름들 (다시 받지 않게) */
    private java.util.Set<String> packed() {
        synchronized (packLock) {
            if (packedNames == null) {
                java.util.Set<String> s = new java.util.HashSet<>();
                File[] zs = packDir().listFiles();
                if (zs != null) for (File z : zs) {
                    if (!z.getName().endsWith(".zip")) continue;
                    try (java.util.zip.ZipFile zf = new java.util.zip.ZipFile(z)) {
                        java.util.Enumeration<? extends ZipEntry> en = zf.entries();
                        while (en.hasMoreElements()) s.add(en.nextElement().getName());
                    } catch (Exception e) { log("묶음 읽기 실패 " + z.getName() + ": " + e); }
                }
                packedNames = s;
            }
            return packedNames;
        }
    }

    /** 3일 이상 지난, 다 받은 낱개 파일을 날짜별 묶음으로. 옮긴 파일 수를 돌려줌. now = 지금(ms) */
    public int compact(long nowMs) throws java.io.IOException {
        if (syncing) return 0;
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.setTimeInMillis(nowMs);
        c.set(java.util.Calendar.HOUR_OF_DAY, 0); c.set(java.util.Calendar.MINUTE, 0); c.set(java.util.Calendar.SECOND, 0); c.set(java.util.Calendar.MILLISECOND, 0);
        c.add(java.util.Calendar.DAY_OF_MONTH, -2);
        long cutoff = c.getTimeInMillis() / 1000;
        SimpleDateFormat df = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        TreeMap<String, List<File>> byDay = new TreeMap<>();
        for (File f : rawFiles()) {
            byte[] id = FileId.fromName(f.getName());
            if (id == null || FileId.ts(id) <= 0 || FileId.ts(id) >= cutoff || !isCompleteFile(id, f, nowMs)) continue;
            String day = df.format(new Date(FileId.ts(id) * 1000L));
            List<File> l = byDay.get(day);
            if (l == null) byDay.put(day, l = new ArrayList<>());
            l.add(f);
        }
        int moved = 0;
        synchronized (packLock) {
            for (java.util.Map.Entry<String, List<File>> e : byDay.entrySet()) {
                File zip = new File(packDir(), e.getKey() + ".zip"), tmp = new File(packDir(), e.getKey() + ".zip.tmp");
                TreeMap<String, byte[]> all = new TreeMap<>();
                if (zip.exists()) try (java.util.zip.ZipFile zf = new java.util.zip.ZipFile(zip)) {
                    java.util.Enumeration<? extends ZipEntry> en = zf.entries();
                    while (en.hasMoreElements()) { ZipEntry ze = en.nextElement(); all.put(ze.getName(), readAll(zf.getInputStream(ze))); }
                }
                for (File f : e.getValue()) all.put(f.getName(), Days.read(f));   // 같은 이름이면 낱개(나중에 받은 것)가 이김
                try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(tmp))) {
                    for (java.util.Map.Entry<String, byte[]> x : all.entrySet()) { z.putNextEntry(new ZipEntry(x.getKey())); z.write(x.getValue()); z.closeEntry(); }
                }
                // 다시 읽어 개수가 맞는지 확인한 뒤에만 바꿔 넣고 낱개를 지움
                int n = 0;
                try (java.util.zip.ZipFile chk = new java.util.zip.ZipFile(tmp)) { n = chk.size(); }
                if (n != all.size() || !tmp.renameTo(zip)) { tmp.delete(); throw new java.io.IOException("묶음 확인 실패 " + e.getKey()); }
                packed().addAll(all.keySet());
                for (File f : e.getValue()) if (f.delete()) moved++;
            }
        }
        if (moved > 0) log("기록 정리: 낱개 파일 " + moved + "개를 " + byDay.size() + "일치 묶음으로 (원본은 묶음 안에 그대로)");
        return moved;
    }

    private static byte[] readAll(java.io.InputStream in) throws java.io.IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] b = new byte[8192]; int n;
        while ((n = in.read(b)) > 0) o.write(b, 0, n);
        return o.toByteArray();
    }

    /** 읽을 거리 하나: 낱개 파일이거나 묶음 안의 항목 */
    public static final class Rec {
        public final String name; final File file, zip;
        Rec(String name, File file, File zip) { this.name = name; this.file = file; this.zip = zip; }
        public byte[] read(java.util.Map<File, java.util.zip.ZipFile> open) throws java.io.IOException {
            if (file != null) return Days.read(file);
            java.util.zip.ZipFile zf = open.get(zip);
            if (zf == null) open.put(zip, zf = new java.util.zip.ZipFile(zip));
            ZipEntry ze = zf.getEntry(name);
            if (ze == null) throw new java.io.IOException("없음 " + name);
            try (java.io.InputStream in = zf.getInputStream(ze)) { return readAll(in); }
        }
    }

    /** 낱개 파일 + 묶음 안 항목을 이름(=시각) 순으로. fromTs(초)보다 하루 이상 앞선 날의 묶음은 안 읽음 */
    public List<Rec> records(long fromTs) {
        TreeMap<String, Rec> m = new TreeMap<>();
        String fromDay = fromTs <= 0 ? "" : new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date((fromTs - 86400) * 1000L));
        File[] zs = packDir().listFiles();
        if (zs != null) for (File z : zs) {
            String n = z.getName();
            if (!n.endsWith(".zip") || n.substring(0, n.length() - 4).compareTo(fromDay) < 0) continue;
            try (java.util.zip.ZipFile zf = new java.util.zip.ZipFile(z)) {
                java.util.Enumeration<? extends ZipEntry> en = zf.entries();
                while (en.hasMoreElements()) { String en1 = en.nextElement().getName(); m.put(en1, new Rec(en1, null, z)); }
            } catch (Exception e) { log("묶음 읽기 실패 " + n + ": " + e); }
        }
        for (File f : rawFiles()) m.put(f.getName(), new Rec(f.getName(), f, null));   // 같은 이름이면 낱개가 이김
        return new ArrayList<>(m.values());
    }

    public static void closeAll(java.util.Map<File, java.util.zip.ZipFile> open) {
        for (java.util.zip.ZipFile z : open.values()) try { z.close(); } catch (Exception ignored) {}
        open.clear();
    }

    // ------------------------------------------------------------------ 파일

    public File rawDir() {
        File d = new File(app.getFilesDir(), "health/raw");
        d.mkdirs();
        return d;
    }

    private File fileFor(byte[] id) { return new File(rawDir(), FileId.name(id)); }

    /** 이미 받았고 더 늘어날 일이 없는 파일인가 (그날이 끝난 뒤에 받은 것, 또는 운동 기록) */
    private boolean isComplete(byte[] id) {
        File f = fileFor(id);
        if (!f.exists()) return packed().contains(f.getName());   // 묶음에 들어간 것은 다 받은 것
        return isCompleteFile(id, f, System.currentTimeMillis());
    }

    private static boolean isCompleteFile(byte[] id, File f, long nowMs) {
        if (f.length() < 13) return false;
        if (FileId.type(id) == 1) return true;
        return f.lastModified() > (FileId.ts(id) + 26 * 3600L) * 1000L;
    }

    public List<File> rawFiles() {
        File[] fs = rawDir().listFiles();
        List<File> l = new ArrayList<>();
        if (fs != null) for (File f : fs) if (f.getName().endsWith(".bin")) l.add(f);
        Collections.sort(l);
        return l;
    }

    /** 받은 파일을 종류·버전별로 센 설명 */
    public String fileSummary() {
        TreeMap<String, Integer> m = new TreeMap<>();
        for (Rec f : records(0)) {
            byte[] id = FileId.fromName(f.name);
            if (id == null) continue;
            boolean sleepV5 = FileId.type(id) == 0 && FileId.subtype(id) == 8 && FileId.version(id) == 5;
            String k = FileId.kind(id) + " v" + (id[5] & 0xff) + (Days.canParse(id) ? "" : sleepV5 ? " (잠든·깬 시각만)" : " (아직 해석 못 함)");
            Integer n = m.get(k);
            m.put(k, n == null ? 1 : n + 1);
        }
        if (m.isEmpty()) return "받은 기록 파일이 없어요";
        StringBuilder sb = new StringBuilder();
        for (java.util.Map.Entry<String, Integer> e : m.entrySet()) sb.append(e.getKey()).append(" × ").append(e.getValue()).append('\n');
        return sb.toString().trim();
    }

    /** 받은 원본 파일을 zip으로 다운로드 폴더에 저장 (분석용). 파일 이름을 돌려줌, 없으면 null */
    public String exportZip() {
        List<Rec> fs = records(0);
        if (fs.isEmpty()) return null;
        java.util.Map<File, java.util.zip.ZipFile> open = new java.util.HashMap<>();
        String name = "MiManager_health_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".zip";
        try {
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            v.put(MediaStore.MediaColumns.MIME_TYPE, "application/zip");
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, "Download");
            Uri uri = app.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (uri == null) return null;
            try (OutputStream o = app.getContentResolver().openOutputStream(uri); ZipOutputStream z = new ZipOutputStream(o)) {
                byte[] b = new byte[16384];
                for (Rec f : fs) {
                    byte[] d;
                    try { d = f.read(open); } catch (Exception e) { continue; }
                    z.putNextEntry(new ZipEntry(f.name));
                    z.write(d);
                    z.closeEntry();
                }
            }
            return name;
        } catch (Exception e) {
            log("내보내기 실패: " + e);
            return null;
        } finally { closeAll(open); }
    }

    // ------------------------------------------------------------------ 파일 번호 (7바이트)

    /** [시각 LE32(초) | 시간대(15분 단위) | 버전 | 종류 1비트·세부 5비트·상세/요약/GPS 2비트] */
    public static final class FileId {
        private FileId() {}
        public static long ts(byte[] id) { return (id[0] & 0xffL) | (id[1] & 0xffL) << 8 | (id[2] & 0xffL) << 16 | (id[3] & 0xffL) << 24; }
        public static int type(byte[] id) { return (id[6] >> 7) & 1; }
        public static int subtype(byte[] id) { return (id[6] & 0x7f) >> 2; }
        public static int detail(byte[] id) { return id[6] & 3; }
        public static int version(byte[] id) { return id[5] & 0xff; }

        public static String name(byte[] id) {
            return String.format(Locale.ROOT, "%010d_%02X%02X%02X%02X%02X%02X%02X.bin", ts(id), id[0], id[1], id[2], id[3], id[4], id[5], id[6]);
        }

        public static byte[] fromName(String n) {
            int u = n.indexOf('_');
            if (u < 0 || n.length() < u + 15) return null;
            try {
                byte[] id = new byte[7];
                for (int i = 0; i < 7; i++) id[i] = (byte) Integer.parseInt(n.substring(u + 1 + i * 2, u + 3 + i * 2), 16);
                return id;
            } catch (NumberFormatException e) { return null; }
        }

        public static String kind(byte[] id) {
            int st = subtype(id), d = detail(id);
            String tail = d == 0 ? "상세" : d == 1 ? "요약" : d == 2 ? "경로" : "기타" + d;
            if (type(id) == 1) return "운동(" + st + ") " + tail;
            switch (st) {
                case 0: return "하루 활동 " + tail;
                case 3: return "수면 단계 " + tail;
                case 6: return "직접 측정 " + tail;
                case 8: return "수면";
                default: return "활동(" + st + ") " + tail;
            }
        }

        public static String label(byte[] id) {
            return new SimpleDateFormat("M/d HH:mm", Locale.KOREA).format(new Date(ts(id) * 1000L)) + " " + kind(id) + " v" + version(id);
        }
    }

    // ------------------------------------------------------------------ 하루 요약 (받은 파일에서 계산)

    public static final class Sleep {
        public long bed, wake;       // 초
        public int minutes() { return (int) ((wake - bed) / 60); }
    }

    public static final class Day {
        public String date;          // yyyy-MM-dd
        public int steps, calories;
        public boolean fromSummary;  // 걸음·칼로리가 워치의 하루 요약 값인가 (아니면 분 단위 합계)
        public int hrMin = 999, hrMax = 0, hrRest = 0, hrAvgSum = 0, standHours = -1;
        long hrSum; int hrN;
        long spo2Sum; int spo2N; long stressSum; int stressN;
        public final int[] hourSteps = new int[24];
        public final int[] hourHrSum = new int[24], hourHrN = new int[24];   // 시간대별 심박(평균 = 합 / 개수) — 워치페이스의 심박 화면용
        public final List<Sleep> sleeps = new ArrayList<>();
        public int hrAvg() { return hrAvgSum > 0 ? hrAvgSum : hrN == 0 ? 0 : (int) (hrSum / hrN); }
        public int spo2Avg() { return spo2N == 0 ? 0 : (int) (spo2Sum / spo2N); }
        public int stressAvg() { return stressN == 0 ? 0 : (int) (stressSum / stressN); }
    }

    /**
     * 받은 파일을 날짜별로 정리.
     *  - 하루 활동 상세(분 단위, 버전 1~4): 워치는 동기화할 때마다 '지난번 이후' 조각을 새 파일로 주고,
     *    앞 파일의 마지막 1분(아직 진행 중이던 분)이 다음 파일 첫 줄에 다시 나온다 → 분 단위로 모아 나중 것이 이김.
     *  - 하루 활동 요약(v5): 워치가 계산한 그날 합계(걸음·칼로리·심박·서 있기). 있으면 이쪽이 정확.
     *  - 수면(v5): 잠든 시각·깬 시각만 읽음 (단계는 아직).
     */
    public static final class Days {
        private Days() {}

        public static boolean canParse(byte[] id) {
            if (FileId.type(id) != 0) return false;
            int st = FileId.subtype(id), d = FileId.detail(id), v = FileId.version(id);
            if (st == 0 && d == 0) return headerSize(v) > 0;
            if (st == 0 && d == 1) return v == 5;
            return false;
        }

        private static int headerSize(int version) {
            switch (version) { case 1: case 2: return 4; case 3: return 5; case 4: return 6; default: return 0; }
        }

        static byte[] read(File f) throws java.io.IOException {
            byte[] d = new byte[(int) f.length()];
            try (FileInputStream in = new FileInputStream(f)) { int o = 0, n; while (o < d.length && (n = in.read(d, o, d.length - o)) > 0) o += n; }
            return d;
        }

        public static List<Day> load(Health hh) {
            TreeMap<String, Day> days = new TreeMap<>(Collections.reverseOrder());
            SimpleDateFormat df = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
            java.util.Calendar cal = java.util.Calendar.getInstance();
            long oldest = System.currentTimeMillis() / 1000 - 31L * 86400;
            // 분(초 단위 시각) → {걸음, 칼로리, 심박, 산소, 스트레스}
            TreeMap<Long, int[]> minutes = new TreeMap<>();
            List<Rec> files = hh.records(oldest);
            java.util.Map<File, java.util.zip.ZipFile> open = new java.util.HashMap<>();
            try {
            for (Rec f : files) {
                byte[] id = FileId.fromName(f.name);
                if (id == null || FileId.type(id) != 0 || FileId.ts(id) < oldest) continue;
                try {
                    if (FileId.subtype(id) == 0 && FileId.detail(id) == 0 && headerSize(FileId.version(id)) > 0) parseMinutes(id, f.read(open), minutes);
                } catch (Exception ignored) {}
            }
            for (java.util.Map.Entry<Long, int[]> e : minutes.entrySet()) {
                long t = e.getKey() * 1000L; int[] v = e.getValue();
                Day day = day(days, df.format(new Date(t)));
                cal.setTimeInMillis(t);
                int hour = cal.get(java.util.Calendar.HOUR_OF_DAY);
                day.steps += v[0]; day.calories += v[1]; day.hourSteps[hour] += v[0];
                if (v[2] > 0 && v[2] < 255) { day.hourHrSum[hour] += v[2]; day.hourHrN[hour]++; }
                if (v[2] > 0 && v[2] < 255) { day.hrSum += v[2]; day.hrN++; if (v[2] < day.hrMin) day.hrMin = v[2]; if (v[2] > day.hrMax) day.hrMax = v[2]; }
                if (v[3] > 0 && v[3] <= 100) { day.spo2Sum += v[3]; day.spo2N++; }
                if (v[4] > 0 && v[4] < 255) { day.stressSum += v[4]; day.stressN++; }
            }
            for (Rec f : files) {
                byte[] id = FileId.fromName(f.name);
                if (id == null || FileId.type(id) != 0 || FileId.ts(id) < oldest) continue;
                try {
                    int st = FileId.subtype(id), dt = FileId.detail(id), v = FileId.version(id);
                    if (st == 0 && dt == 1 && v == 5) parseSummary(id, f.read(open), day(days, df.format(new Date(FileId.ts(id) * 1000L))));
                    else if (st == 8 && v == 5) parseSleep(f.read(open), days, df);
                } catch (Exception ignored) {}
            }
            } finally { closeAll(open); }
            return new ArrayList<>(days.values());
        }

        private static Day day(TreeMap<String, Day> days, String key) {
            Day d = days.get(key);
            if (d == null) { d = new Day(); d.date = key; days.put(key, d); }
            return d;
        }

        private static long u32(byte[] d, int p) { return (d[p] & 0xffL) | (d[p + 1] & 0xffL) << 8 | (d[p + 2] & 0xffL) << 16 | (d[p + 3] & 0xffL) << 24; }

        // 하루 요약 v5: 머리말 4B | 걸음 LE32 | 3B | 안정 심박 | 최고 심박+시각 | 최저 심박+시각 | 평균 심박 | 스트레스 3B | 서 있기(시간별 비트 3B) | 칼로리 LE16 …
        private static void parseSummary(byte[] id, byte[] d, Day day) {
            int p = 8 + 4;
            if (d.length < p + 26 + 4) return;
            day.steps = (int) u32(d, p);
            day.hrRest = d[p + 7] & 0xff;
            int max = d[p + 8] & 0xff, min = d[p + 13] & 0xff, avg = d[p + 18] & 0xff;
            if (max > 0 && max < 255) day.hrMax = max;
            if (min > 0 && min < 255) day.hrMin = min;
            if (avg > 0 && avg < 255) day.hrAvgSum = avg;
            int stand = (d[p + 22] & 0xff) | (d[p + 23] & 0xff) << 8 | (d[p + 24] & 0xff) << 16;
            day.standHours = Integer.bitCount(stand);
            day.calories = (d[p + 25] & 0xff) | (d[p + 26] & 0xff) << 8;
            day.fromSummary = true;
        }

        // 수면 v5: 머리말 3B | 잠든 시각 LE32 | 깬 시각 LE32 | … (단계 정보는 아직 해석 못 함)
        private static void parseSleep(byte[] d, TreeMap<String, Day> days, SimpleDateFormat df) {
            if (d.length < 8 + 3 + 8 + 4) return;
            long bed = u32(d, 11), wake = u32(d, 15);
            if (bed < 1_000_000_000L || wake <= bed || wake - bed > 20 * 3600) return;
            Day day = day(days, df.format(new Date(wake * 1000L)));
            for (Sleep s : day.sleeps) if (s.bed == bed) { if (wake > s.wake) s.wake = wake; return; }
            Sleep s = new Sleep(); s.bed = bed; s.wake = wake;
            day.sleeps.add(s);
        }

        // 분마다: 머리말의 4비트 묶음이 '이 항목이 있는가'를 알려 주고, 있으면 8/16비트 값을 읽는다
        private static void parseMinutes(byte[] id, byte[] d, TreeMap<Long, int[]> out) {
            int version = FileId.version(id), hs = headerSize(version);
            int end = d.length - 4, pos = 8;
            if (pos + hs > end) return;
            byte[] header = Arrays.copyOfRange(d, pos, pos + hs);
            pos += hs;
            long t = FileId.ts(id);
            int[] p = {pos};
            while (p[0] < end) {
                int[] g = {-1};
                int[] m = new int[5];
                int extra = 0;
                int v = group(header, g, d, p, end, 16);
                if (v >= 0) {
                    if (has(header, g[0], 1)) extra = bits(v, 16, 1, 1);
                    if (has(header, g[0], 2)) m[0] = bits(v, 16, 2, 14);
                }
                v = group(header, g, d, p, end, 8);
                if (v >= 0 && has(header, g[0], 1)) m[1] = bits(v, 8, 2, 6);
                group(header, g, d, p, end, 8);
                group(header, g, d, p, end, 16);
                v = group(header, g, d, p, end, 8);
                if (v >= 0 && has(header, g[0], 0)) m[2] = v;
                group(header, g, d, p, end, 8);
                group(header, g, d, p, end, 16);
                if (version >= 3) {
                    v = group(header, g, d, p, end, 8);
                    if (v >= 0 && has(header, g[0], 0)) m[3] = v;
                    v = group(header, g, d, p, end, 8);
                    if (v >= 0 && has(header, g[0], 0)) m[4] = v;
                }
                if (extra == 1) group(header, g, d, p, end, 8);
                if (version >= 4) { group(header, g, d, p, end, 16); group(header, g, d, p, end, 16); }
                out.put(t, m);
                t += 60;
            }
        }

        private static int nibble(byte[] header, int g) {
            int b = header[g / 2] & 0xff;
            return g % 2 == 0 ? b >> 4 : b & 0x0f;
        }

        /** 다음 묶음으로 넘어가 값이 있으면 읽어 돌려줌. 없으면 -1 */
        private static int group(byte[] header, int[] g, byte[] d, int[] p, int end, int nBits) {
            g[0]++;
            int n = nBits / 8;
            if (g[0] >= header.length * 2) { p[0] += n; return -1; }
            if ((nibble(header, g[0]) & 8) == 0) return -1;
            if (p[0] + n > end) { p[0] = end; return -1; }
            int v = n == 1 ? d[p[0]] & 0xff : (d[p[0]] & 0xff) | (d[p[0] + 1] & 0xff) << 8;
            p[0] += n;
            return v;
        }

        private static boolean has(byte[] header, int g, int idx) {
            return g < header.length * 2 && (nibble(header, g) & (1 << (2 - idx))) != 0;
        }

        private static int bits(int v, int size, int idx, int n) {
            int shift = size - idx - n;
            return (v >> shift) & ((1 << n) - 1);
        }
    }
}
