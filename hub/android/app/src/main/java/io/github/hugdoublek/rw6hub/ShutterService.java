package io.github.hugdoublek.rw6hub;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayDeque;

/**
 * 워치 셔터 (워치 퀵앱 '카메라 셔터' io.github.hugdoublek.rw6cam → {cam:1 사진 / 2 동영상 버튼(t=타이머 초) / 3 일시정지·다시 / 5 지금 녹화}) → 폰에 열려 있는 카메라 앱의 셔터를 대신 누른다.
 * 워치 기본 카메라 앱은 블루투스 HID 방식인데 중국판 펌웨어가 HID 켜기(2/8)에 답하지 않아 못 씀 → 접근성으로 대신함.
 *  1) 화면에서 '셔터/촬영' 버튼을 찾아 누름  2) 못 찾았는데 카메라 앱이면 셔터 자리(아래 가운데)를 톡 누름
 *  3) 카메라 앱이 아니면 카메라를 열어 줌 (한 번 더 누르면 찍힘)
 * 화면 내용은 셔터 버튼을 찾을 때만 보고, 저장하거나 밖으로 보내지 않는다.
 */
public class ShutterService extends AccessibilityService {

    public static final String WATCH_PACKAGE = "io.github.hugdoublek.rw6cam";
    private static volatile ShutterService inst;
    private static final String[] WORDS = {"shutter", "셔터", "촬영", "take picture", "take photo", "capture", "사진 찍기"};

    public static boolean enabled(Context c) {
        if (inst != null) return true;
        try {
            String s = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            return s != null && s.contains(new ComponentName(c, ShutterService.class).flattenToString());
        } catch (Exception e) { return false; }
    }

    private static final String[] REC = {"record", "녹화", "동영상 촬영", "shutter", "셔터", "촬영", "capture"};
    private static final String[] STOP = {"stop", "중지", "정지", "종료", "녹화 끝"};
    private static final String[] PAUSE = {"pause", "일시정지", "일시 정지", "일시중지", "일시 중지"};
    private static final String[] RESUME = {"resume", "다시 시작", "재개", "계속", "이어서"};
    private static final String[] NOT_PHOTO = {"동영상", "video", "record", "녹화", "설정", "setting"};
    private static final String[] NOT_BTN = {"설정", "setting"};
    private static final String[] NOT_STOP = {"pause", "일시", "resume", "설정", "setting"};
    /** 동영상 상태: 0 안 찍는 중, 1 녹화 중, 2 일시정지 (우리가 누른 것 기준 — 폰에서 직접 누르면 어긋날 수 있음) */
    private static volatile int video;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static volatile long busyUntil;

    /** 워치가 버튼을 눌렀을 때 (아무 스레드). what: 1 사진, 5 녹화 시작, 8 녹화 끝, 3 일시정지/다시 촬영, 6 동영상 모드로, 7 사진 모드로 (2 = 예전 워치 앱의 동영상 버튼). timer: 워치 타이머 초 */
    /** 0.102: 워치 누름을 받은 때 (기록에 걸린 시간을 붙임) */
    private static volatile long trigAt = 0;

    public static void trigger(Context c, int what, int timer) {
        final Context app = c.getApplicationContext();
        trigAt = android.os.SystemClock.elapsedRealtime();
        MAIN.post(() -> {
            ShutterService s = inst;
            if (s == null) { if (what != 9) reply(app, "접근성 권한이 꺼져 있어요 (Mi Manager 첫 화면 → 카메라 셔터)", "폰에서 권한을 켜 주세요", false); return; }
            if (what == 9) { s.closeCamera(app); return; }   // 0.104: 워치 카메라 앱을 나감 → 폰 카메라도 닫음 (하던 일이 있어도)
            long now = android.os.SystemClock.elapsedRealtime();
            if (now < busyUntil) { WatchLink.get(app).log("워치 셔터: 앞의 일을 하는 중이라 이번 누름은 넘김"); return; }
            busyUntil = now + 6000;
            try {
                if (what == 2) s.videoPress(app, timer);          // 예전 워치 앱(1.4)
                else if (what == 5) s.recordStart(app);
                else if (what == 8) s.recordStop(app);
                else if (what == 3) s.pauseToggle(app);
                else if (what == 6) s.videoMode(app);
                else if (what == 7) s.photoMode(app);
                else s.photo(app);
            } catch (Exception e) { reply(app, "실패 " + e, "실패했어요", false); }
        });
    }

    /** 결과를 기록하고 워치에 알림. v = 화면에서 읽은 실제 상태(0 안 찍는 중, 1 녹화 중, 2 일시정지), w=1 이면 워치가 타이머를 센 뒤 {cam:5}를 보냄 */
    private static void reply(Context app, String log, String watch, boolean countdown) {
        busyUntil = 0;
        long took = trigAt > 0 ? android.os.SystemClock.elapsedRealtime() - trigAt : -1;
        WatchLink.get(app).log("워치 셔터: " + log + (took >= 0 && took < 60000 ? " [" + took + "ms]" : ""));
        try {
            org.json.JSONObject o = new org.json.JSONObject().put("r", watch).put("v", video);
            // m = 지금 카메라 모드(0 사진, 1 동영상) — 알 수 있을 때만 보냄
            try {
                ShutterService me = inst;
                if (video != 0) o.put("m", 1);
                else if (me != null) { String md = me.mode(); if (isVideoMode(md)) o.put("m", 1); else if (isPhotoMode(md)) o.put("m", 0); }
            } catch (Exception ignored) {}
            if (countdown) o.put("w", 1);
            QuickApps.get(app).sendMessage(WATCH_PACKAGE, o.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8), err -> {});
        } catch (Exception ignored) {}
    }

    private boolean clickNode(AccessibilityNodeInfo n) {
        if (n == null) return false;
        AccessibilityNodeInfo t = n;
        for (int i = 0; i < 3 && t != null && !t.isClickable(); i++) t = t.getParent();
        if (t != null && t.isClickable() && t.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true;
        Rect b = new Rect(); n.getBoundsInScreen(b);
        return !b.isEmpty() && tap(b.centerX(), b.centerY());
    }

    /** 화면을 보고 실제 상태를 읽음 (삼성: 녹화 중엔 stop_button·recording_time 이 있음, pause_button 설명이 '일시정지'면 녹화 중·아니면 멈춘 상태) */
    private int readState() {
        java.util.ArrayList<AccessibilityNodeInfo> stop = byId("stop_button");
        if (stop.isEmpty() && byId("recording_time").isEmpty()) return video = 0;
        if (!byId("resume_button").isEmpty()) return video = 2;
        for (AccessibilityNodeInfo n : byId("pause_button")) {
            // 아이디(pause_button)엔 늘 pause가 들어 있으니 설명만 봄: '일시정지'면 녹화 중, '계속'이면 멈춘 상태
            String d = n.getContentDescription() == null ? "" : n.getContentDescription().toString().toLowerCase();
            if (d.contains("계속") || d.contains("resume") || d.contains("다시") || d.contains("재개")) return video = 2;
            return video = 1;
        }
        return video = 1;
    }

    @Override protected void onServiceConnected() { inst = this; }
    @Override public boolean onUnbind(Intent i) { inst = null; return super.onUnbind(i); }
    @Override public void onDestroy() { inst = null; super.onDestroy(); }
    @Override public void onAccessibilityEvent(AccessibilityEvent e) {}
    @Override public void onInterrupt() {}

    private String pkg() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        return root == null || root.getPackageName() == null ? "" : root.getPackageName().toString();
    }

    private static boolean isCamera(String pkg) {
        String p = pkg.toLowerCase();
        return p.contains("camera") || p.contains("cam.") || p.contains("snowcorp");
    }

    /** 찾은 버튼 누르기. 눌렀으면 버튼 이름, 아니면 null */
    private String press(String[] words, String[] not) {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return null;
        AccessibilityNodeInfo n = find(root, words, not);
        if (n == null) return null;
        AccessibilityNodeInfo t = n;
        for (int i = 0; i < 4 && t != null && !t.isClickable(); i++) t = t.getParent();
        if (t != null && t.isClickable() && t.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return label(n);
        Rect b = new Rect(); n.getBoundsInScreen(b);
        if (!b.isEmpty() && tap(b.centerX(), b.centerY())) return label(n) + " (자리 누름)";
        return null;
    }

    private boolean tapShutterSpot() {
        DisplayMetrics m = getResources().getDisplayMetrics();
        int w = m.widthPixels, h = m.heightPixels;
        return w < h ? tap(w / 2f, h * 0.86f) : tap(w * 0.88f, h / 2f);
    }

    /** 못 찾았을 때 기록용: 화면에 보이는 누를 수 있는 것들의 이름 */
    private String dump() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return "(화면을 읽지 못함)";
        StringBuilder sb = new StringBuilder();
        ArrayDeque<AccessibilityNodeInfo> q = new ArrayDeque<>();
        q.add(root);
        int seen = 0, got = 0;
        while (!q.isEmpty() && seen++ < 600 && got < 30) {
            AccessibilityNodeInfo n = q.poll();
            if (n == null) continue;
            if (n.isVisibleToUser() && n.isClickable()) {
                String l = label(n).trim();
                if (!l.isEmpty()) { sb.append(got++ == 0 ? "" : " / ").append(l); }
            }
            for (int i = 0; i < n.getChildCount(); i++) q.add(n.getChild(i));
        }
        return sb.length() == 0 ? "(이름 있는 버튼 없음)" : sb.toString();
    }

    private static final String[] TAB_VIDEO = {"동영상", "video", "비디오"};
    private static final String[] TAB_PHOTO = {"사진", "photo", "picture"};
    private static final String[] NOT_TAB = {"촬영", "녹화", "record", "설정", "setting", "크기", "size", "해상도", "화질", "보기", "갤러리", "gallery", "편집", "필터"};

    /** 카메라 아래쪽 모드 줄('사진 | 동영상 | 더보기')에서 그 모드를 눌러 바꿈. 눌렀으면 이름, 못 찾으면 null */
    private String tab(String[] names) {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return null;
        ArrayDeque<AccessibilityNodeInfo> q = new ArrayDeque<>();
        q.add(root);
        AccessibilityNodeInfo best = null;
        int bestScore = 0, seen = 0;
        while (!q.isEmpty() && seen++ < 800) {
            AccessibilityNodeInfo n = q.poll();
            if (n == null) continue;
            if (n.isVisibleToUser()) {
                String d = n.getContentDescription() == null ? "" : n.getContentDescription().toString().trim().toLowerCase(),
                        t = n.getText() == null ? "" : n.getText().toString().trim().toLowerCase();
                int score = 0;
                for (String w : names) {
                    if (t.equals(w) || d.equals(w)) score = Math.max(score, 4);
                    else if ((t.startsWith(w) && t.length() <= 14) || (d.startsWith(w) && d.length() <= 14)) score = Math.max(score, 2);
                }
                if (score > 0) for (String w : NOT_TAB) if (t.contains(w) || d.contains(w)) { score = 0; break; }
                if (score > 0 && n.isClickable()) score++;
                if (score > bestScore) { bestScore = score; best = n; }
            }
            for (int i = 0; i < n.getChildCount(); i++) q.add(n.getChild(i));
        }
        if (best == null) return null;
        Rect b = new Rect(); best.getBoundsInScreen(b);
        // 모드 줄은 글자를 직접 톡 눌러야 바뀌는 경우가 많아 자리 누르기를 먼저, 안 되면 클릭 동작
        if (!b.isEmpty() && tap(b.centerX(), b.centerY())) return label(best);
        AccessibilityNodeInfo t = best;
        for (int i = 0; i < 3 && t != null && !t.isClickable(); i++) t = t.getParent();
        if (t != null && t.isClickable() && t.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return label(best);
        return null;
    }

    /** 가운데 셔터 버튼(삼성: normal_center_button 등 …center_button)과 그 설명. 없으면 null */
    private AccessibilityNodeInfo center() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return null;
        ArrayDeque<AccessibilityNodeInfo> q = new ArrayDeque<>();
        q.add(root);
        int seen = 0;
        while (!q.isEmpty() && seen++ < 800) {
            AccessibilityNodeInfo n = q.poll();
            if (n == null) continue;
            String id = n.getViewIdResourceName();
            if (id != null && id.contains("center_button") && n.isVisibleToUser()) return n;
            for (int i = 0; i < n.getChildCount(); i++) q.add(n.getChild(i));
        }
        return null;
    }

    private String centerDesc() {
        AccessibilityNodeInfo n = center();
        return n == null ? "" : label(n).toLowerCase();
    }

    private static boolean videoWords(String d) { return d.contains("동영상") || d.contains("녹화") || d.contains("video") || d.contains("record"); }

    /** 미리보기 화면을 옆으로 밀어 모드 바꾸기 (next: 사진→동영상 쪽) */
    private boolean swipe(boolean next) {
        DisplayMetrics m = getResources().getDisplayMetrics();
        int w = m.widthPixels, h = m.heightPixels;
        Path p = new Path();
        if (w < h) { p.moveTo(w * (next ? 0.78f : 0.22f), h * 0.45f); p.lineTo(w * (next ? 0.22f : 0.78f), h * 0.45f); }
        else { p.moveTo(w * 0.45f, h * (next ? 0.22f : 0.78f)); p.lineTo(w * 0.45f, h * (next ? 0.78f : 0.22f)); }
        return dispatchGesture(new GestureDescription.Builder().addStroke(new GestureDescription.StrokeDescription(p, 0, 160)).build(), null, null);
    }

    /** 기록용: 화면에 보이는 모든 글자·설명 (누를 수 없는 것 포함) */
    private String dumpAll() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return "(화면을 읽지 못함)";
        StringBuilder sb = new StringBuilder();
        ArrayDeque<AccessibilityNodeInfo> q = new ArrayDeque<>();
        q.add(root);
        int seen = 0, got = 0;
        while (!q.isEmpty() && seen++ < 800 && got < 45) {
            AccessibilityNodeInfo n = q.poll();
            if (n == null) continue;
            if (n.isVisibleToUser()) {
                String t = n.getText() == null ? "" : n.getText().toString().trim();
                String l = (t.isEmpty() ? "" : "'" + t + "' ") + label(n).trim();
                if (!l.trim().isEmpty()) sb.append(got++ == 0 ? "" : " / ").append(l.trim()).append(n.isClickable() ? "" : "(x)");
            }
            for (int i = 0; i < n.getChildCount(); i++) q.add(n.getChild(i));
        }
        return sb.length() == 0 ? "(글자 없음)" : sb.toString();
    }

    private boolean clickCenter() {
        AccessibilityNodeInfo n = center();
        if (n != null) {
            if (n.isClickable() && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true;
            Rect b = new Rect(); n.getBoundsInScreen(b);
            if (!b.isEmpty() && tap(b.centerX(), b.centerY())) return true;
        }
        return tapShutterSpot();
    }

    private interface Cond { boolean ok(); }
    private interface Res { void done(boolean ok); }

    /** 0.3초마다 화면을 다시 보며 조건이 될 때까지 기다림 (tries번까지) */
    private void poll(Context app, Cond c, int tries, Res r) { pollFast(app, c, tries * 2, r); }

    /** 0.102: 0.15초마다 확인 (예전 0.3초 — 바뀐 걸 더 빨리 알아챔) */
    private void pollFast(Context app, Cond c, int tries, Res r) {
        boolean ok = false;
        try { ok = c.ok(); } catch (Exception ignored) {}
        if (ok || tries <= 0) {
            try { r.done(ok); } catch (Exception e) { if (app != null) reply(app, "실패 " + e, "실패했어요", false); }
            return;
        }
        busyUntil = android.os.SystemClock.elapsedRealtime() + 6000;
        MAIN.postDelayed(() -> pollFast(app, c, tries - 1, r), 150);
    }

    /** 가운데 버튼이 '녹화 시작'으로 바뀌었는지 (동영상 모드 화면이 다 준비됐다는 표시) */
    private boolean recordReady() {
        String d = centerDesc();
        return d.contains("녹화") || d.contains("record");
    }

    /** 동영상 모드에서 녹화 시작: 가운데 버튼이 '녹화 시작'이 될 때까지 기다렸다 누르고, 정말 시작됐는지 화면으로 확인 */
    private void record(Context app) {
        if (!isCamera(pkg())) { reply(app, "카메라 화면이 아니에요 (" + pkg() + ")", "폰에서 카메라를 열어 주세요", false); return; }
        if (readState() != 0) { reply(app, "이미 녹화 중이에요", video == 2 ? "일시정지" : "녹화 중", false); return; }
        String m = mode();
        if (!isVideoMode(m)) { reply(app, "동영상 모드가 아니에요 (" + m + ")", "동영상을 다시 눌러 주세요", false); return; }
        poll(app, this::recordReady, 10, ready -> {
            if (!clickCenter()) { reply(app, "녹화 버튼을 못 눌렀어요 화면: " + dumpAll(), "녹화를 시작하지 못했어요", false); return; }
            poll(app, () -> readState() != 0, 10, ok -> {
                if (ok) reply(app, "녹화 시작" + (ready ? "" : " (가운데 버튼 이름은 안 바뀌었음)"), "녹화 중", false);
                else reply(app, "녹화 버튼을 눌렀는데 시작되지 않았어요 화면: " + dumpAll(), "녹화를 시작하지 못했어요", false);
            });
        });
    }

    /** 화면에서 아이디에 key가 든 보이는 것들 */
    private java.util.ArrayList<AccessibilityNodeInfo> byId(String key) {
        java.util.ArrayList<AccessibilityNodeInfo> out = new java.util.ArrayList<>();
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return out;
        ArrayDeque<AccessibilityNodeInfo> q = new ArrayDeque<>();
        q.add(root);
        int seen = 0;
        while (!q.isEmpty() && seen++ < 800) {
            AccessibilityNodeInfo n = q.poll();
            if (n == null) continue;
            String id = n.getViewIdResourceName();
            if (id != null && id.contains(key) && n.isVisibleToUser()) out.add(n);
            for (int i = 0; i < n.getChildCount(); i++) q.add(n.getChild(i));
        }
        return out;
    }

    /** 지금 카메라 모드 이름 (삼성: shooting_mode_list 의 설명 "사진, 모드" → "사진"). 모르면 "" */
    private String mode() {
        for (AccessibilityNodeInfo n : byId("shooting_mode_list")) {
            CharSequence d = n.getContentDescription();
            if (d == null) continue;
            String t = d.toString();
            int c = t.indexOf(',');
            return (c > 0 ? t.substring(0, c) : t).trim();
        }
        return "";
    }

    private static boolean isVideoMode(String m) { String t = m.toLowerCase(); return t.equals("동영상") || t.equals("video") || t.equals("비디오"); }
    private static boolean isPhotoMode(String m) { String t = m.toLowerCase(); return t.equals("사진") || t.equals("photo") || t.equals("picture"); }

    /** 모드 줄에서 지금 고른 것(화면 가운데에 가장 가까운 것)의 옆 칸을 톡 누름. right: 사진→동영상 쪽 */
    private boolean tapNeighbor(boolean right) {
        java.util.ArrayList<AccessibilityNodeInfo> items = byId("shooting_mode_item");
        if (items.size() < 2) return false;
        final java.util.ArrayList<Rect> rs = new java.util.ArrayList<>();
        for (AccessibilityNodeInfo n : items) { Rect r = new Rect(); n.getBoundsInScreen(r); if (!r.isEmpty()) rs.add(r); }
        if (rs.size() < 2) return false;
        int minX = Integer.MAX_VALUE, maxX = 0, minY = Integer.MAX_VALUE, maxY = 0;
        for (Rect r : rs) { minX = Math.min(minX, r.centerX()); maxX = Math.max(maxX, r.centerX()); minY = Math.min(minY, r.centerY()); maxY = Math.max(maxY, r.centerY()); }
        final boolean horiz = (maxX - minX) >= (maxY - minY);
        java.util.Collections.sort(rs, (x, y) -> horiz ? x.centerX() - y.centerX() : x.centerY() - y.centerY());
        DisplayMetrics m = getResources().getDisplayMetrics();
        int mid = horiz ? m.widthPixels / 2 : m.heightPixels / 2, cur = 0, best = Integer.MAX_VALUE;
        for (int i = 0; i < rs.size(); i++) { int d = Math.abs((horiz ? rs.get(i).centerX() : rs.get(i).centerY()) - mid); if (d < best) { best = d; cur = i; } }
        int to = cur + (right ? 1 : -1);
        if (to < 0 || to >= rs.size()) return false;
        return tap(rs.get(to).centerX(), rs.get(to).centerY());
    }

    private interface Done { void run(boolean ok, String path); }

    /** 모드 줄 순서에서의 자리: 싱글테이크 0 | 사진 1 | 동영상 2 | 그 밖(더보기 쪽) 3 */
    private static int modeIndex(String m) {
        String t = m.toLowerCase();
        if (t.contains("싱글") || t.contains("single")) return 0;
        if (isPhotoMode(m)) return 1;
        if (isVideoMode(m)) return 2;
        return 3;
    }

    /** 모드 줄의 칸 순서가 화면 좌표에서 거꾸로인지 — 화면 방향(0·90·180·270도)별로 따로 기억. 처음 값은 짐작, 잘못 가면 고쳐 저장 */
    private static final boolean[] FLIP = {false, true, true, false};
    private static boolean flipLoaded;
    private static volatile boolean modeFlip;   // 마지막에 쓴 값 (기록용)

    private int rotation() {
        try { return ((android.view.WindowManager) getSystemService(WINDOW_SERVICE)).getDefaultDisplay().getRotation() & 3; }
        catch (Exception e) { return 0; }
    }

    private void loadFlip() {
        if (flipLoaded) return;
        flipLoaded = true;
        try {
            android.content.SharedPreferences sp = getSharedPreferences("shutter", MODE_PRIVATE);
            for (int i = 0; i < 4; i++) if (sp.contains("flip" + i)) FLIP[i] = sp.getBoolean("flip" + i, FLIP[i]);
        } catch (Exception ignored) {}
    }

    private void saveFlip(int rot, boolean v) {
        FLIP[rot] = v;
        try { getSharedPreferences("shutter", MODE_PRIVATE).edit().putBoolean("flip" + rot, v).apply(); } catch (Exception ignored) {}
    }

    /**
     * 모드 줄에서 target 모드의 칸을 바로 누름. cur = 지금 모드 자리(싱글테이크0·사진1·동영상2).
     * 지금 고른 칸은 화면 가운데에 오므로, 보이는 칸들 중 가운데 칸이 몇 번째인지로 순서가 바른지 거꾸로인지를 그 자리에서 판단함
     * (판단이 안 되는 배치면 화면 방향별로 기억해 둔 값을 씀). 돌려주는 글: 누른 방법, 못 눌렀으면 null
     */
    private String tapMode(int cur, int target) {
        java.util.ArrayList<AccessibilityNodeInfo> items = byId("shooting_mode_item");
        final java.util.ArrayList<Rect> rs = new java.util.ArrayList<>();
        for (AccessibilityNodeInfo n : items) { Rect r = new Rect(); n.getBoundsInScreen(r); if (!r.isEmpty()) rs.add(r); }
        int n = rs.size();
        if (n < 2) return null;
        int minX = Integer.MAX_VALUE, maxX = 0, minY = Integer.MAX_VALUE, maxY = 0;
        for (Rect r : rs) { minX = Math.min(minX, r.centerX()); maxX = Math.max(maxX, r.centerX()); minY = Math.min(minY, r.centerY()); maxY = Math.max(maxY, r.centerY()); }
        final boolean horiz = (maxX - minX) >= (maxY - minY);
        java.util.Collections.sort(rs, (x, y) -> horiz ? x.centerX() - y.centerX() : x.centerY() - y.centerY());
        DisplayMetrics m = getResources().getDisplayMetrics();
        int mid = horiz ? m.widthPixels / 2 : m.heightPixels / 2, k = 0, best = Integer.MAX_VALUE;
        for (int i = 0; i < n; i++) { int d = Math.abs((horiz ? rs.get(i).centerX() : rs.get(i).centerY()) - mid); if (d < best) { best = d; k = i; } }
        loadFlip();
        int rot = rotation();
        boolean flip = FLIP[rot];
        String how = "기억";
        // 칸이 4개(싱글테이크·사진·동영상·더보기 모두)면 가운데 칸의 자리로 순서를 알 수 있음. 3개여도 싱글테이크(맨 끝)면 알 수 있음
        if (n == 4 && cur >= 0 && cur <= 3 && k != 3 - k) {
            if (k == cur && k != 3 - cur) { flip = false; how = "자리"; }
            else if (k == 3 - cur && k != cur) { flip = true; how = "자리"; }
        } else if (n == 3 && cur == 0) {
            if (k == 0) { flip = false; how = "자리"; } else if (k == 2) { flip = true; how = "자리"; }
        }
        if (how.equals("자리") && flip != FLIP[rot]) saveFlip(rot, flip);
        modeFlip = flip;
        int to = k + (flip ? -(target - cur) : (target - cur));
        if (to < 0 || to >= n) {   // 그쪽엔 칸이 없음 → 순서를 거꾸로 알고 있었음
            flip = !flip; saveFlip(rot, flip); modeFlip = flip; how = "뒤집음";
            to = k + (flip ? -(target - cur) : (target - cur));
            if (to < 0 || to >= n) return null;
        }
        if (!tap(rs.get(to).centerX(), rs.get(to).centerY())) return null;
        return how + (flip ? "·거꾸로" : "") + " " + (horiz ? "가로" : "세로") + n + "칸 " + (k + 1) + "→" + (to + 1) + "번째, 화면 " + (rot * 90) + "도";
    }

    /** 원하는 모드(동영상/사진)의 칸을 눌러 감. 누른 뒤 모드 이름이 바뀔 때까지 기다렸다 확인하고, 다른 데로 갔으면 방향을 고쳐 다시 감 */
    private void goMode(boolean wantVideo, int step, String path, Done done) {
        final String m = mode();
        final String p2 = path + (path.isEmpty() ? "" : " → ") + (m.isEmpty() ? "?" : m);
        if (wantVideo ? isVideoMode(m) : isPhotoMode(m)) { done.run(true, p2); return; }
        if (step >= 5 || m.isEmpty()) { done.run(false, p2); return; }
        final int from = modeIndex(m), target = wantVideo ? 2 : 1;
        final String how = tapMode(from, target);
        if (how == null) { done.run(false, p2 + " (모드 칸 못 누름)"); return; }
        final int rot = rotation();
        final boolean used = modeFlip;
        final String p3 = p2 + " [" + how + "]";
        // 모드 이름이 바뀔 때까지(최대 3초) 기다린 뒤, 화면이 자리 잡도록 0.4초 더
        poll(null, () -> { String now = mode(); return !now.isEmpty() && !now.equals(m); }, 10, changed -> MAIN.postDelayed(() -> {
            try {
                String now = mode();
                if (!now.isEmpty()) {
                    int to = modeIndex(now);
                    if (to != from && to != target && (to > from) != (target > from)) saveFlip(rot, !used);   // 반대쪽으로 갔음 → 이 화면 방향의 순서를 고쳐 기억
                }
                goMode(wantVideo, step + 1, p3, done);
            } catch (Exception e) { done.run(false, p3 + " " + e); }
        }, 400));
    }

    /** 동영상 버튼: 녹화 중이면 끝냄 / 동영상 모드가 아니면 모드만 바꿈(녹화 안 함) / 동영상 모드면 녹화 시작(타이머가 있으면 워치가 센 뒤) */
    private void videoPress(Context app, int timer) {
        if (!isCamera(pkg())) {
            try { openCamera(); }
            catch (Exception e) { reply(app, "카메라를 열지 못했어요 (" + e.getClass().getSimpleName() + ")", "카메라를 못 열었어요", false); return; }
            busyUntil = android.os.SystemClock.elapsedRealtime() + 9000;
            MAIN.postDelayed(() -> { try { toVideoMode(app); } catch (Exception e) { reply(app, "실패 " + e, "실패했어요", false); } }, 2200);
            return;
        }
        if (readState() != 0) {   // 녹화 끝
            java.util.ArrayList<AccessibilityNodeInfo> st = byId("stop_button");
            String b = !st.isEmpty() && clickNode(st.get(0)) ? label(st.get(0)) : press(STOP, NOT_STOP);
            if (b == null) { reply(app, "녹화 끝 버튼을 못 눌렀어요 화면: " + dumpAll(), "끝내지 못했어요", false); return; }
            final String bb = b;
            MAIN.postDelayed(() -> {
                try {
                    if (readState() == 0) reply(app, "녹화 끝 (버튼: " + bb + ")", "녹화를 끝냈어요", false);
                    else reply(app, "녹화 끝 버튼을 눌렀는데 아직 녹화 중이에요 화면: " + dumpAll(), "끝내지 못했어요", false);
                } catch (Exception e) { reply(app, "실패 " + e, "실패했어요", false); }
            }, 1200);
            return;
        }
        if (isVideoMode(mode())) {
            if (timer > 0) reply(app, "동영상 타이머 " + timer + "초 시작", "다시 누르면 취소", true);
            else record(app);
            return;
        }
        toVideoMode(app);
    }

    private static volatile long closedAt = 0;

    /** 0.104: 워치 카메라 앱을 나가면 폰 카메라도 닫음. 카메라가 앞에 떠 있을 때만(다른 앱이면 건드리지 않음).
     *  녹화 중이면 먼저 끝내고(화면에서 끝난 걸 확인), 홈으로. 꺼진/잠긴 화면에서 우리가 연 카메라였으면 다시 잠금. */
    private void closeCamera(Context app) {
        long now = android.os.SystemClock.elapsedRealtime();
        if (now - closedAt < 3000) return;   // 같은 신호가 두 번 옴(뒤로 + 앱 끝날 때)
        closedAt = now;
        final String p = pkg();
        if (!isCamera(p)) { WatchLink.get(app).log("워치 셔터: 워치 앱을 나감 — 폰 카메라가 앞에 없어 그대로 둠 (" + p + ")"); return; }
        busyUntil = now + 6000;
        Runnable home = () -> {
            boolean ok = false, lock = false;
            try { ok = performGlobalAction(GLOBAL_ACTION_HOME); } catch (Exception ignored) {}
            // 잠금화면 위 카메라였으면(지금 잠겨 있음) 화면도 다시 끔 — 잠금을 푼 채 쓰던 중이면 안 끔
            boolean locked = false;
            try { locked = ((android.app.KeyguardManager) getSystemService(KEYGUARD_SERVICE)).isKeyguardLocked(); } catch (Exception ignored) {}
            if (locked && android.os.Build.VERSION.SDK_INT >= 28) {
                try { lock = performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN); } catch (Exception ignored) {}
            }
            boolean slept = locked;
            wasAsleep = false;
            video = 0;
            busyUntil = 0;
            long took = trigAt > 0 ? android.os.SystemClock.elapsedRealtime() - trigAt : -1;
            WatchLink.get(app).log("워치 셔터: 워치 앱을 나가서 폰 카메라 닫음 " + (ok ? "O" : "X (홈 동작 실패)") + (slept ? (lock ? ", 화면 다시 잠금" : ", 다시 잠그지 못함") : "") + (took >= 0 && took < 60000 ? " [" + took + "ms]" : ""));
        };
        if (readState() != 0) {   // 녹화 중·일시정지 중이면 먼저 끝냄 (저장되게)
            java.util.ArrayList<AccessibilityNodeInfo> st = byId("stop_button");
            String b = !st.isEmpty() && clickNode(st.get(0)) ? label(st.get(0)) : press(STOP, NOT_STOP);
            WatchLink.get(app).log("워치 셔터: 나가기 전에 녹화 끝 " + (b != null ? "(버튼: " + b + ")" : "버튼을 못 찾음"));
            poll(app, () -> readState() == 0, 10, ok -> home.run());
            return;
        }
        home.run();
    }

    /** 방금 연 카메라가 '꺼진/잠긴 화면에서' 연 것인지 (그러면 뜨는 데 더 오래 걸림) */
    private static volatile boolean wasAsleep;

    /** 카메라 열기. 폰 화면이 꺼져 있거나 잠겨 있으면 화면을 켜고 잠금화면 위 카메라로 엶(잠금은 안 풀림) */
    private void openCamera() {
        boolean off = false, locked = false;
        try { off = !((android.os.PowerManager) getSystemService(POWER_SERVICE)).isInteractive(); } catch (Exception ignored) {}
        try { locked = ((android.app.KeyguardManager) getSystemService(KEYGUARD_SERVICE)).isKeyguardLocked(); } catch (Exception ignored) {}
        wasAsleep = off || locked;
        if (wasAsleep) startActivity(new Intent(this, WakeCameraActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
        else startActivity(new Intent("android.media.action.STILL_IMAGE_CAMERA").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    /** 카메라가 닫혀 있으면 열고 조금 기다린 뒤 then 실행 */
    private void withCamera(Context app, Runnable then) {
        if (isCamera(pkg())) { then.run(); return; }
        try { openCamera(); }
        catch (Exception e) { reply(app, "카메라를 열지 못했어요 (" + e.getClass().getSimpleName() + ")", "카메라를 못 열었어요", false); return; }
        busyUntil = android.os.SystemClock.elapsedRealtime() + 12000;
        // 0.102: 정해진 2.2초(꺼진 화면 4.2초) 대신 카메라 화면에 가운데 버튼이 보일 때까지 (최대 6초/9초) + 자리 잡게 0.25초
        final long t0 = android.os.SystemClock.elapsedRealtime();
        pollFast(app, () -> isCamera(pkg()) && !centerDesc().isEmpty(), wasAsleep ? 60 : 40, ready -> MAIN.postDelayed(() -> {
            try {
                if (!isCamera(pkg())) { reply(app, "카메라 화면이 아니에요 (" + pkg() + ")", "폰에서 카메라를 열어 주세요", false); return; }
                WatchLink.get(app).log("워치 셔터: 카메라 뜸 " + (android.os.SystemClock.elapsedRealtime() - t0) + "ms" + (ready ? "" : " (가운데 버튼은 못 봄)"));
                busyUntil = android.os.SystemClock.elapsedRealtime() + 9000;
                then.run();
            } catch (Exception e) { reply(app, "실패 " + e, "실패했어요", false); }
        }, 250));
    }

    /** 워치 '동영상' 글자: 동영상 모드로만 바꿈 */
    private void videoMode(Context app) {
        withCamera(app, () -> {
            if (readState() != 0) { reply(app, "이미 녹화 중이에요", video == 2 ? "일시정지" : "녹화 중", false); return; }
            busyUntil = android.os.SystemClock.elapsedRealtime() + 9000;
            goMode(true, 0, "", (ok, path) -> {
                if (ok) reply(app, "동영상 모드로 바꿈 (" + path + (modeFlip ? ", 칸 순서 거꾸로" : "") + ")", "동영상", false);
                else reply(app, "동영상 모드로 못 바꿨어요 (" + path + ") 화면: " + dumpAll(), "동영상 모드로 못 바꿨어요", false);
            });
        });
    }

    /** 워치 '사진' 글자: 사진 모드로만 바꿈 */
    private void photoMode(Context app) {
        withCamera(app, () -> {
            if (readState() != 0) { reply(app, "녹화 중이라 모드를 안 바꿈", video == 2 ? "일시정지" : "녹화 중", false); return; }
            busyUntil = android.os.SystemClock.elapsedRealtime() + 9000;
            goMode(false, 0, "", (ok, path) -> {
                if (ok) reply(app, "사진 모드로 바꿈 (" + path + ")", "사진", false);
                else reply(app, "사진 모드로 못 바꿨어요 (" + path + ") 화면: " + dumpAll(), "사진 모드로 못 바꿨어요", false);
            });
        });
    }

    /** 워치 빨간 원: 녹화 시작 (동영상 모드가 아니면 먼저 바꿈) */
    private void recordStart(Context app) {
        withCamera(app, () -> {
            if (readState() != 0) { reply(app, "이미 녹화 중이에요", video == 2 ? "일시정지" : "녹화 중", false); return; }
            if (isVideoMode(mode())) { record(app); return; }
            busyUntil = android.os.SystemClock.elapsedRealtime() + 12000;
            goMode(true, 0, "", (ok, path) -> {
                if (!ok) { reply(app, "동영상 모드로 못 바꿨어요 (" + path + ") 화면: " + dumpAll(), "동영상 모드로 못 바꿨어요", false); return; }
                MAIN.postDelayed(() -> { try { record(app); } catch (Exception e) { reply(app, "실패 " + e, "실패했어요", false); } }, 300);
            });
        });
    }

    /** 워치 빨간 네모: 녹화 끝 */
    private void recordStop(Context app) {
        if (readState() == 0) { reply(app, "녹화 중이 아니에요", "녹화 중이 아니에요", false); return; }
        java.util.ArrayList<AccessibilityNodeInfo> st = byId("stop_button");
        String b = !st.isEmpty() && clickNode(st.get(0)) ? label(st.get(0)) : press(STOP, NOT_STOP);
        if (b == null) { reply(app, "녹화 끝 버튼을 못 눌렀어요 화면: " + dumpAll(), "끝내지 못했어요", false); return; }
        final String bb = b;
        poll(app, () -> readState() == 0, 12, ok -> {
            if (ok) reply(app, "녹화 끝 (버튼: " + bb + ")", "녹화를 끝냈어요", false);
            else reply(app, "녹화 끝 버튼을 눌렀는데 아직 녹화 중이에요 화면: " + dumpAll(), "끝내지 못했어요", false);
        });
    }

    private void toVideoMode(Context app) {
        if (!isCamera(pkg())) { reply(app, "카메라 화면이 아니에요 (" + pkg() + ")", "폰에서 카메라를 열어 주세요", false); return; }
        busyUntil = android.os.SystemClock.elapsedRealtime() + 9000;
        goMode(true, 0, "", (ok, path) -> {
            video = 0;
            if (ok) reply(app, "동영상 모드로 바꿈 (" + path + ")", "동영상 모드\n한 번 더 누르면 녹화", false);
            else reply(app, "동영상 모드로 못 바꿨어요 (" + path + ") 화면: " + dumpAll(), "동영상 모드로 못 바꿨어요", false);
        });
    }

    private void pauseToggle(Context app) {
        int st = readState();
        if (st == 0) { reply(app, "녹화 중이 아니에요", "녹화 중이 아니에요", false); return; }
        boolean toPause = st == 1;
        String b = null;
        java.util.ArrayList<AccessibilityNodeInfo> ns = byId(toPause ? "pause_button" : "resume_button");
        if (ns.isEmpty() && !toPause) ns = byId("pause_button");   // 같은 버튼이 '다시 시작'으로 바뀌는 경우
        if (!ns.isEmpty() && clickNode(ns.get(0))) b = label(ns.get(0));
        if (b == null) b = press(toPause ? PAUSE : RESUME, NOT_BTN);
        if (b == null) { reply(app, (toPause ? "일시정지" : "다시 촬영") + " 버튼을 못 찾았어요 화면: " + dumpAll(), "버튼을 못 찾았어요", false); return; }
        final String bb = b;
        final int want = toPause ? 2 : 1;
        poll(app, () -> readState() == want, 8, ok -> {
            int now = video;
            reply(app, (toPause ? "일시정지" : "다시 촬영") + (ok ? "" : " 버튼을 눌렀는데 상태가 안 바뀜") + " (버튼: " + bb + ")" + (ok ? "" : " 화면: " + dumpAll()),
                    now == 2 ? "일시정지" : now == 1 ? "녹화 중" : "녹화가 끝났어요", false);
        });
    }

    /** 사진 버튼: 녹화 중이면 '캡처', 동영상 모드면 사진 모드로 바꾼 뒤 찍음 */
    private void photo(Context app) {
        if (!isCamera(pkg())) { withCamera(app, () -> photo(app)); return; }
        boolean cam = true;
        if (cam && readState() != 0) {
            String b = press(new String[]{"캡처", "capture", "snapshot"}, NOT_BTN);
            reply(app, b != null ? "찍음 (녹화 중 캡처: " + b + ")" : "녹화 중 캡처 버튼을 못 찾았어요 화면: " + dumpAll(), b != null ? "찍었어요" : "못 찍었어요", false);
            return;
        }
        video = 0;
        String m = cam ? mode() : "";
        if (cam && !m.isEmpty() && !isPhotoMode(m)) {
            busyUntil = android.os.SystemClock.elapsedRealtime() + 9000;
            goMode(false, 0, "", (ok, path) -> {
                if (!ok) { reply(app, "사진 모드로 못 바꿨어요 (" + path + ") 화면: " + dumpAll(), "사진 모드로 못 바꿨어요", false); return; }
                shootReply(app, " (" + path + ")");
            });
            return;
        }
        shootReply(app, "");
    }

    private void shootReply(Context app, String extra) {
        String r = shoot();
        reply(app, r + extra, r.startsWith("찍음") ? "찍었어요" : r.startsWith("카메라를 열었어요") ? "카메라를 열었어요\n한 번 더 누르세요" : r.startsWith("셔터 버튼을 못 찾아") ? "셔터 자리를 눌렀어요" : "못 찍었어요", false);
    }

    private String shoot() {
        String pkg = pkg();
        String b = press(WORDS, NOT_PHOTO);
        if (b != null) return "찍음 (버튼: " + b + ")";
        if (isCamera(pkg)) {
            return tapShutterSpot() ? "셔터 버튼을 못 찾아 셔터 자리를 눌렀어요 (" + pkg + ")" : "셔터를 누르지 못했어요 (" + pkg + ")";
        }
        try {
            openCamera();
            return "카메라를 열었어요. 한 번 더 누르면 찍어요";
        } catch (Exception e) {
            return "폰에서 카메라를 먼저 열어 주세요 (" + e.getClass().getSimpleName() + ")";
        }
    }

    private static String label(AccessibilityNodeInfo n) {
        String id = n.getViewIdResourceName();
        CharSequence d = n.getContentDescription();
        return (d != null ? d.toString() : "") + (id != null ? " " + id.substring(id.indexOf('/') + 1) : "");
    }

    /** 화면에서 셔터로 보이는 버튼 찾기 (아이디·설명·글자에 셔터/촬영 등이 든 것) */
    private static AccessibilityNodeInfo find(AccessibilityNodeInfo root, String[] words, String[] not) {
        ArrayDeque<AccessibilityNodeInfo> q = new ArrayDeque<>();
        q.add(root);
        AccessibilityNodeInfo best = null;
        int bestScore = 0, seen = 0;
        while (!q.isEmpty() && seen++ < 600) {
            AccessibilityNodeInfo n = q.poll();
            if (n == null) continue;
            if (n.isVisibleToUser()) {
                String id = n.getViewIdResourceName(), d = n.getContentDescription() == null ? "" : n.getContentDescription().toString(),
                        t = n.getText() == null ? "" : n.getText().toString();
                String all = ((id == null ? "" : id.substring(id.indexOf('/') + 1)) + "|" + d + "|" + t).toLowerCase();
                int score = 0;
                for (String w : words) if (all.contains(w)) { score = 2; break; }
                if (score > 0) for (String w : not) if (all.contains(w)) { score = 0; break; }
                if (score > 0 && n.isClickable()) score++;
                if (score > bestScore) { bestScore = score; best = n; }
            }
            for (int i = 0; i < n.getChildCount(); i++) q.add(n.getChild(i));
        }
        return best;
    }

    private boolean tap(float x, float y) {
        Path p = new Path();
        p.moveTo(x, y);
        GestureDescription g = new GestureDescription.Builder().addStroke(new GestureDescription.StrokeDescription(p, 0, 60)).build();
        return dispatchGesture(g, null, null);
    }
}
