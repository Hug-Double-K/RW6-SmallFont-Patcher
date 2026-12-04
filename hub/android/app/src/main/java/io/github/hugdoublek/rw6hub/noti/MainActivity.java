package io.github.hugdoublek.rw6hub.noti;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import io.github.hugdoublek.rw6hub.wear.Permission;
import io.github.hugdoublek.rw6hub.wear.Node;

/** 설정 화면: 권한, 글자 크기, 대상 앱, 테스트 */
public class MainActivity extends Activity {

    private static final int BG = 0xFF101114, CARD = 0xFF1C1E24, LINE = 0xFF2B2E37, TEXT = 0xFFF2F3F5, SUB = 0xFF9AA0AC,
            ACCENT = 0xFFFF6FA8, OK = 0xFF3DDC97, WARN = 0xFFFFB067, BAD = 0xFFFF6B6B;

    private Prefs prefs;
    private TextView stateView, status, log, checkOut, diag, hist, otherValue;
    private View dot;
    private LinearLayout setupBox, moreBox;
    private TextView moreArrow;
    private android.widget.Switch nativeOnlySw;
    private ImageView preview;
    private Node node;

    /** 1.0(사용자 요청 2026-12-03): Mi Manager 첫 화면과 같은 카드 모양으로 정리 — 상태 / 보낼 알림 / 워치에서 / 워치 기본 알림 / 점검·기록(접힘) / 맨 아래 테스트 알림 */
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = new Prefs(this);
        if (getActionBar() != null) getActionBar().hide();
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(14), dp(18), dp(14), dp(28));
        root.addView(label("RW6 알림", 26, TEXT, true));

        // ---- 상태 ----
        LinearLayout c = card(root, null);
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        dot = new View(this);
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(dp(10), dp(10));
        dl.rightMargin = dp(10);
        head.addView(dot, dl);
        stateView = label("상태 확인 중…", 19, TEXT, true);
        head.addView(stateView);
        c.addView(head);
        status = label("", 13, SUB, false);
        status.setPadding(0, dp(6), 0, 0);
        c.addView(status);
        // 처음 한 번만 하는 설정: 필요할 때만 보임
        setupBox = new LinearLayout(this);
        setupBox.setOrientation(LinearLayout.VERTICAL);
        c.addView(setupBox);

        // ---- 보낼 알림 ----
        c = card(root, "보낼 알림");
        toggle(c, "카카오톡", null, prefs.kakao(), prefs::setKakao);
        line(c);
        toggle(c, "문자 메시지", null, prefs.sms(), prefs::setSms);
        line(c);
        otherValue = valueRow(c, "그 밖의 앱", v -> pickOtherApps());
        refreshOtherLabel();
        line(c);
        toggle(c, "사진 함께 보내기", "사진·이모티콘을 그림으로 보냄", prefs.pictures(), prefs::setPictures);
        line(c);
        toggle(c, "사진 있는 알림만 보내기", "글 알림은 워치 기본 팝업으로", prefs.photoOnly(), prefs::setPhotoOnly);

        // ---- 워치에서 ----
        c = card(root, "워치에서");
        toggle(c, "진동 울리기", null, prefs.vibrate(), prefs::setVibrate);
        line(c);
        toggle(c, "화면 깨우기", "보여 주는 시간 동안 화면을 켜 둠", prefs.wake(), prefs::setWake);
        line(c);
        // 보여 주는 시간: 3~30초, 0.5초 간격
        slider(c, "알림 보여 주는 시간", 54, (prefs.wakeTenths() - 30) / 5,
                (v, ap) -> { if (ap) prefs.setWakeTenths(30 + v * 5); return String.format(java.util.Locale.US, "%.1f초", (ap ? 30 + v * 5 : prefs.wakeTenths()) / 10f); },
                "만지면 15초, 눌러서 읽는 동안은 최대 3분");
        line(c);
        toggle(c, "폰이 방해금지면 조용히", "진동·화면 켜기 안 함", prefs.followDnd(), prefs::setFollowDnd);
        line(c);
        toggle(c, "같은 대화방 묶어 보기", "누르면 그 방 메시지 전부", prefs.group(), prefs::setGroup);
        line(c);
        slider(c, "글자 크기", 40 - 14, prefs.fontSize() - 14,
                (v, ap) -> { if (ap) { prefs.setFontSize(v + 14); refreshPreview(); } return (v + 14) + "px"; }, null);
        preview = new ImageView(this);
        preview.setAdjustViewBounds(true);
        preview.setBackgroundColor(Color.BLACK);
        LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(dp(180), LinearLayout.LayoutParams.WRAP_CONTENT);
        pl.bottomMargin = dp(10);
        c.addView(preview, pl);
        line(c);
        slider(c, "보관할 알림", 60, prefs.maxSave() - 20,
                (v, ap) -> { if (ap) prefs.setMaxSave(20 + v); return (20 + v) + "개"; }, "바꾸면 다음 알림부터 적용 · 고정한 메시지는 따로 30개");

        // ---- 워치 기본 알림 (사용자 선택 '다': 셋 다 남기고 한곳에) ----
        c = card(root, "워치 기본 알림");
        // 워치 알림 센터에 올린 줄은 누르면 '무시'만 있고 앱이 열리지 않음 (샤오미 개발 도구의 한계)
        toggle(c, "알림 개수 한 줄", "'RW6 알림 - 3건'만 표시 · 눌러도 앱은 안 열림", prefs.watchList(), prefs::setWatchList);
        line(c);
        toggle(c, "알림마다 한 줄", "보낸 사람·내용을 기본 목록에도", prefs.nativeLine(), on -> { prefs.setNativeLine(on); syncNativeOnly(); });
        line(c);
        nativeOnlySw = toggle(c, "기본 목록으로만 보내기", "RW6 알림 앱은 안 띄움 (사진·고정 없음)", prefs.nativeOnly(), prefs::setNativeOnly);
        syncNativeOnly();

        // ---- 점검·기록 (접힘) ----
        c = card(root, null);
        LinearLayout moreRow = rowBase("점검·기록", "상태 점검 · 최근 기록 · 카톡 분석");
        moreArrow = label("›", 22, SUB, false);
        moreArrow.setPadding(dp(10), 0, dp(2), 0);
        moreRow.addView(moreArrow);
        moreRow.setOnClickListener(v -> {
            boolean open = moreBox.getVisibility() != View.VISIBLE;
            moreBox.setVisibility(open ? View.VISIBLE : View.GONE);
            moreArrow.setRotation(open ? 90 : 0);
        });
        c.addView(moreRow);
        moreBox = new LinearLayout(this);
        moreBox.setOrientation(LinearLayout.VERTICAL);
        moreBox.setVisibility(View.GONE);
        c.addView(moreBox);
        moreBox.addView(pill("지금 상태 점검", false, v -> {
            checkOut.setText("점검 중…");
            HealthCheck.run(this, false, (text, problem) -> checkOut.setText(text));
        }), topMargin(4));
        checkOut = label("6시간마다 자동으로도 점검해요", 13, SUB, false);
        checkOut.setPadding(0, dp(6), 0, dp(6));
        checkOut.setTextIsSelectable(true);
        moreBox.addView(checkOut);
        moreBox.addView(subTitle("최근 기록 (사진이 빠지면 여기 이유가 남아요)"));
        hist = label("", 12, SUB, false);
        hist.setTextIsSelectable(true);
        moreBox.addView(hist);
        moreBox.addView(subTitle("마지막 카톡 알림 분석"));
        diag = label("", 12, SUB, false);
        diag.setTextIsSelectable(true);
        moreBox.addView(diag);

        // ---- 맨 아래: 테스트 알림 ----
        root.addView(pill("워치로 테스트 알림 보내기", true, v -> sendTest()), topMargin(18));
        log = label("", 13, SUB, false);
        log.setGravity(Gravity.CENTER_HORIZONTAL);
        log.setPadding(0, dp(8), 0, 0);
        root.addView(log);

        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(BG);
        sv.addView(root);
        setContentView(sv);
        refreshPreview();
    }

    private void syncNativeOnly() {
        if (nativeOnlySw == null) return;
        boolean on = prefs.nativeLine();
        View r = (View) nativeOnlySw.getParent();
        nativeOnlySw.setEnabled(on);
        r.setEnabled(on);
        r.setAlpha(on ? 1f : 0.4f);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshStatus();
        HealthCheck.schedule(this);
        // 안드로이드 13 이상은 점검 알림을 띄우려면 허락이 필요
        // (한 번만 물음: 거절한 뒤 계속 물으면 화면이 깜빡이며 반복될 수 있음)
        if (android.os.Build.VERSION.SDK_INT >= 33 && !prefs.askedNotif()
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            prefs.setAskedNotif();
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 3);
        }
    }

    private void refreshStatus() {
        boolean listener = isListenerEnabled();
        if (listener && !NotiListener.connected) {
            // 앱 업데이트 뒤에는 시스템이 수신 서비스를 다시 붙여주지 않는 경우가 많아 직접 요청
            try { NotificationListenerService.requestRebind(new ComponentName(this, NotiListener.class)); } catch (Throwable ignored) { }
        }
        log.setText("최근 전송: " + prefs.lastLog());
        diag.setText(prefs.diag());
        hist.setText(prefs.history());
        refreshSetup(listener);
        showState(listener, "확인 중…", false);
        Wearable.getNodeApi(this).getConnectedNodes()
                .addOnSuccessListener(nodes -> {
                    node = (nodes == null || nodes.isEmpty()) ? null : nodes.get(0);
                    if (node == null) { setStatus(listener, "연결 안 됨 (Mi Manager 첫 화면에서 연결 확인)", true); return; }
                    Wearable.getAuthApi(this).checkPermission(node.id, Permission.DEVICE_MANAGER)
                            .addOnSuccessListener(ok -> setStatus(listener, node.name + (ok ? " 연결됨" : " · 워치 권한 없음"), !ok))
                            .addOnFailureListener(e -> setStatus(listener, node.name + " · 권한 확인 실패", true));
                    Wearable.getNodeApi(this).isWearAppInstalled(node.id)
                            .addOnSuccessListener(inst -> { if (!inst) setStatus(listener, node.name + " · 워치 앱 미설치 (.rpk 설치)", true); });
                })
                .addOnFailureListener(e -> setStatus(listener, "조회 실패: " + e.getMessage(), true));
    }

    private void setStatus(boolean listener, String watch, boolean problem) {
        runOnUiThread(() -> showState(listener, watch, problem));
    }

    /** 상태 카드: 맨 위 한 줄(정상/확인 필요) + 작은 글씨 세부 */
    private void showState(boolean listener, String watch, boolean watchProblem) {
        String mine = "?";
        try { mine = Wearable.PHONE_VERSION; } catch (Throwable ignored) { }
        String w = prefs.watchVer();
        boolean verBad = !w.isEmpty() && !w.equals(mine);
        boolean listenBad = !listener || !NotiListener.connected;
        boolean bad = listenBad || watchProblem || verBad;
        boolean checking = watch.startsWith("확인 중");
        stateView.setText(checking && !listenBad ? "확인 중…" : bad ? "확인이 필요해요" : "정상 작동 중");
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        g.setColor(checking && !listenBad ? SUB : bad ? WARN : OK);
        dot.setBackground(g);
        StringBuilder t = new StringBuilder();
        t.append(!listener ? "알림 접근 꺼짐 ← 아래에서 허용" : NotiListener.connected ? "알림 접근 허용됨" : "수신 서비스 끊김 ← 알림 접근을 껐다 켜거나 폰 재시작");
        t.append(" · 워치 ").append(watch);
        t.append("\n버전 폰 ").append(mine).append(" / 워치 ").append(w.isEmpty() ? "(알림을 한 번 받으면 표시)" : w);
        if (verBad) t.append(" ← 워치 앱도 ").append(mine).append("(으)로 설치");
        status.setText(t);
    }

    /** '처음 한 번만' 버튼: 아직 안 된 것만 상태 카드 안에 보임 */
    private void refreshSetup(boolean listener) {
        setupBox.removeAllViews();
        if (!listener) setupBox.addView(pill("알림 접근 허용", true, v ->
                startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))), topMargin(10));
        PowerManager pm = getSystemService(PowerManager.class);
        if (pm != null && !pm.isIgnoringBatteryOptimizations(getPackageName()))
            setupBox.addView(pill("배터리 최적화 제외 (알림이 늦거나 끊기지 않게)", false, v -> askBattery()), topMargin(8));
    }

    private void requestWatchPermission() {
        if (node == null) { log.setText("워치가 연결되어 있지 않아요."); return; }
        Wearable.getAuthApi(this).requestPermission(node.id, Permission.DEVICE_MANAGER, Permission.NOTIFY)
                .addOnSuccessListener(perms -> { log.setText("워치 권한 허용됨"); refreshStatus(); })
                .addOnFailureListener(e -> log.setText("워치 권한 요청 실패: " + e.getMessage()));
    }

    private void askBattery() {
        PowerManager pm = getSystemService(PowerManager.class);
        if (pm != null && pm.isIgnoringBatteryOptimizations(getPackageName())) { log.setText("이미 제외되어 있어요."); return; }
        startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName())));
    }

    private void sendTest() {
        log.setText("전송 중…");
        String b64 = Renderer.toBase64Jpeg(Renderer.sample(prefs.fontSize()));
        WatchSender.send(this, b64, (ok, msg) -> {
            prefs.setLastLog(NotiListener.now() + " 테스트 → " + msg);
            log.setText((ok ? "보냄 · " : "실패 · ") + msg);
        });
    }

    private void refreshPreview() {
        preview.setImageBitmap(Renderer.sample(prefs.fontSize()));
    }

    /** 설치된 앱 목록에서 알림을 보낼 앱을 직접 고른다 */
    /** 설치된 앱 목록에서 알림을 보낼 앱을 직접 고른다 (아이콘 표시, 선택한 앱은 위로) */
    private void pickOtherApps() {
        final android.content.pm.PackageManager pm = getPackageManager();
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        java.util.List<android.content.pm.ResolveInfo> found = pm.queryIntentActivities(launcher, 0);
        java.util.Set<String> skip = new java.util.HashSet<>(java.util.Arrays.asList(Prefs.SMS));
        skip.add(Prefs.KAKAO);
        skip.add(getPackageName());
        final java.util.Set<String> chosen = new java.util.HashSet<>(prefs.otherApps());

        // 패키지별로 한 번만 (여러 런처 액티비티 중복 제거)
        java.util.LinkedHashMap<String, android.content.pm.ResolveInfo> byPkg = new java.util.LinkedHashMap<>();
        for (android.content.pm.ResolveInfo ri : found) {
            String pkg = ri.activityInfo.packageName;
            if (skip.contains(pkg) || byPkg.containsKey(pkg)) continue;
            byPkg.put(pkg, ri);
        }
        final java.util.List<Row> rows = new java.util.ArrayList<>();
        for (android.content.pm.ResolveInfo ri : byPkg.values()) {
            Row r = new Row();
            r.pkg = ri.activityInfo.packageName;
            r.label = ri.loadLabel(pm).toString();
            r.ri = ri;
            r.checked = chosen.contains(r.pkg);
            rows.add(r);
        }
        sortRows(rows);

        final java.util.HashMap<String, android.graphics.drawable.Drawable> iconCache = new java.util.HashMap<>();
        final android.widget.BaseAdapter adapter = new android.widget.BaseAdapter() {
            @Override public int getCount() { return rows.size(); }
            @Override public Object getItem(int p) { return rows.get(p); }
            @Override public long getItemId(int p) { return p; }
            @Override public android.view.View getView(int p, android.view.View cv, android.view.ViewGroup parent) {
                android.widget.LinearLayout row;
                if (cv instanceof android.widget.LinearLayout) row = (android.widget.LinearLayout) cv;
                else {
                    row = new android.widget.LinearLayout(MainActivity.this);
                    row.setOrientation(android.widget.LinearLayout.HORIZONTAL);
                    row.setGravity(android.view.Gravity.CENTER_VERTICAL);
                    int pd = Math.round(12 * getResources().getDisplayMetrics().density);
                    row.setPadding(pd, pd, pd, pd);
                    android.widget.ImageView icon = new android.widget.ImageView(MainActivity.this);
                    int sz = Math.round(32 * getResources().getDisplayMetrics().density);
                    android.widget.LinearLayout.LayoutParams il = new android.widget.LinearLayout.LayoutParams(sz, sz);
                    il.rightMargin = pd;
                    row.addView(icon, il);
                    android.widget.TextView name = new android.widget.TextView(MainActivity.this);
                    name.setTextSize(16);
                    row.addView(name, new android.widget.LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                    android.widget.CheckBox cb = new android.widget.CheckBox(MainActivity.this);
                    cb.setClickable(false);
                    cb.setFocusable(false);
                    row.addView(cb);
                    row.setTag(new android.view.View[]{icon, name, cb});
                }
                Row r = rows.get(p);
                android.view.View[] v = (android.view.View[]) row.getTag();
                android.graphics.drawable.Drawable d = iconCache.get(r.pkg);
                if (d == null) { try { d = r.ri.loadIcon(pm); } catch (Throwable t) { d = null; } iconCache.put(r.pkg, d); }
                ((android.widget.ImageView) v[0]).setImageDrawable(d);
                ((android.widget.TextView) v[1]).setText(r.label);
                ((android.widget.CheckBox) v[2]).setChecked(r.checked);
                return row;
            }
        };
        android.widget.ListView list = new android.widget.ListView(this);
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, pos, id) -> {
            Row r = rows.get(pos);
            r.checked = !r.checked;
            adapter.notifyDataSetChanged();
        });
        new android.app.AlertDialog.Builder(this)
                .setTitle("알림을 보낼 앱 선택")
                .setView(list)
                .setPositiveButton("저장", (d, w) -> {
                    java.util.Set<String> out = new java.util.HashSet<>();
                    for (Row r : rows) if (r.checked) out.add(r.pkg);
                    prefs.setOtherApps(out);
                    refreshOtherLabel();
                })
                .setNegativeButton("취소", null)
                .show();
    }

    private static final class Row {
        String pkg, label;
        android.content.pm.ResolveInfo ri;
        boolean checked;
    }

    /** 선택된 앱을 위로, 그 안에서는 이름순 */
    private static void sortRows(java.util.List<Row> rows) {
        java.util.Collections.sort(rows, (a, b) -> {
            if (a.checked != b.checked) return a.checked ? -1 : 1;
            return a.label.compareToIgnoreCase(b.label);
        });
    }

    private void refreshOtherLabel() {
        int n = prefs.otherApps().size();
        otherValue.setText(n == 0 ? "없음" : n + "개");
    }

    private boolean isListenerEnabled() {
        String flat = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        return flat != null && flat.contains(new ComponentName(this, NotiListener.class).flattenToString());
    }

    // ---- 화면 부품 (Mi Manager 첫 화면과 같은 모양) ----
    interface Setter { void set(boolean v); }
    /** apply=false 면 글자만(처음 표시), true 면 설정에 저장하고 글자 */
    interface Slide { String set(int v, boolean apply); }

    private TextView label(String text, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        return t;
    }

    private TextView subTitle(String s) {
        TextView t = label(s, 13, ACCENT, true);
        t.setPadding(0, dp(12), 0, dp(4));
        return t;
    }

    private LinearLayout.LayoutParams topMargin(int d) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(d);
        return lp;
    }

    private LinearLayout card(LinearLayout root, String title) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(CARD);
        bg.setCornerRadius(dp(18));
        c.setBackground(bg);
        c.setPadding(dp(16), dp(14), dp(16), dp(14));
        root.addView(c, topMargin(14));
        if (title != null) {
            TextView t = label(title, 13, ACCENT, true);
            t.setPadding(0, 0, 0, dp(6));
            c.addView(t);
        }
        return c;
    }

    private void line(LinearLayout parent) {
        View v = new View(this);
        v.setBackgroundColor(LINE);
        parent.addView(v, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(1) / 2)));
    }

    private LinearLayout rowBase(String title, String sub) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, dp(11), 0, dp(11));
        r.setMinimumHeight(dp(52));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(label(title, 16, TEXT, false));
        if (sub != null) {
            TextView s = label(sub, 13, SUB, false);
            s.setPadding(0, dp(2), 0, 0);
            texts.addView(s);
        }
        r.addView(texts, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        android.util.TypedValue tv = new android.util.TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true);
        r.setBackgroundResource(tv.resourceId);
        r.setClickable(true);
        return r;
    }

    private android.widget.Switch toggle(LinearLayout parent, String title, String sub, boolean value, Setter s) {
        LinearLayout r = rowBase(title, sub);
        android.widget.Switch sw = new android.widget.Switch(this);
        sw.setChecked(value);
        sw.setOnCheckedChangeListener((b, on) -> s.set(on));
        r.addView(sw);
        r.setOnClickListener(v -> { if (sw.isEnabled()) sw.toggle(); });
        parent.addView(r);
        return sw;
    }

    /** 오른쪽에 값 + › 가 있는 누르는 줄. 값 글자를 돌려줌 */
    private TextView valueRow(LinearLayout parent, String title, View.OnClickListener l) {
        LinearLayout r = rowBase(title, null);
        TextView value = label("", 15, SUB, false);
        r.addView(value);
        TextView arrow = label("›", 22, SUB, false);
        arrow.setPadding(dp(8), 0, dp(2), 0);
        r.addView(arrow);
        r.setOnClickListener(l);
        parent.addView(r);
        return value;
    }

    /** 제목·값 한 줄 + 막대 + (있으면) 작은 설명. 값 글자를 돌려줌 */
    private TextView slider(LinearLayout parent, String title, int max, int progress, Slide s, String note) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, dp(11), 0, dp(8));
        LinearLayout top = new LinearLayout(this);
        top.addView(label(title, 16, TEXT, false), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        TextView value = label("", 15, SUB, false);
        top.addView(value);
        box.addView(top);
        SeekBar bar = new SeekBar(this);
        bar.setMax(max);
        bar.setProgress(Math.max(0, Math.min(max, progress)));
        android.content.res.ColorStateList acc = android.content.res.ColorStateList.valueOf(ACCENT);
        bar.setProgressTintList(acc);
        bar.setThumbTintList(acc);
        bar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFF4A4E58));
        bar.setPadding(dp(4), dp(10), dp(4), dp(4));
        value.setText(s.set(bar.getProgress(), false));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int v, boolean u) { if (u) value.setText(s.set(v, true)); }
            @Override public void onStartTrackingTouch(SeekBar sb) { }
            @Override public void onStopTrackingTouch(SeekBar sb) { }
        });
        box.addView(bar);
        if (note != null) {
            TextView n = label(note, 13, SUB, false);
            n.setPadding(0, dp(4), 0, 0);
            box.addView(n);
        }
        parent.addView(box);
        return value;
    }

    /** 둥근 버튼. primary면 강조색으로 채움 */
    private Button pill(String text, boolean primary, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(14);
        b.setTextColor(primary ? 0xFF1A0A12 : TEXT);
        if (primary) b.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setCornerRadius(dp(22));
        if (primary) bg.setColor(ACCENT); else { bg.setColor(0xFF272A33); bg.setStroke(Math.max(1, dp(1)), LINE); }
        b.setBackground(bg);
        b.setStateListAnimator(null);
        b.setMinHeight(dp(44));
        b.setMinimumHeight(dp(44));
        b.setPadding(dp(14), 0, dp(14), 0);
        b.setOnClickListener(l);
        return b;
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
