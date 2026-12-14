package io.github.hugdoublek.rw6hub;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 크라운 음성 '기록·번역' 결과를 폰에 남김 (0.122).
 * 남길 곳은 설정에서 따로 켜고 끔(pref hub): crownList 목록(기본 켬) · crownNotify 알림(기본 켬) · crownClip 클립보드(기본 끔)
 * · crownShare 메모 앱으로 넘기기(기본 끔 — 알림을 누르면 공유 창이 뜸; 뒤에서 도는 앱은 화면을 직접 못 띄움).
 * 워치 화면: crownShow(기본 켬)면 결과 글, 끄면 '보냄'만.
 */
public final class CrownNotes {
    private CrownNotes() {}

    private static final String CHANNEL = "crown_notes";

    public static File file(Context c) {
        return new File(c.getApplicationContext().getFilesDir(), "crown/notes.txt");
    }

    public static List<CrownText.Entry> list(Context c) { return CrownText.load(file(c)); }

    public static String when(long t) {
        return new SimpleDateFormat("M월 d일 HH:mm", Locale.KOREA).format(new Date(t));
    }

    /** 공유·복사할 때의 글: 번역이면 번역문 뒤에 원문 */
    public static String full(CrownText.Entry e) {
        if (CrownText.KIND_TRANS.equals(e.kind) && !e.src.isEmpty()) return e.text + "\n(" + e.src + ")";
        return e.text;
    }

    /**
     * 기록·번역 한 건을 처리하고 워치 화면에 띄울 글을 돌려줌. 메인 스레드에서 부를 것(클립보드).
     * @param cmd 'NOTE' 또는 'TRANS <언어>'  @param heard 들은 말(번역이면 원문)  @param text 기록할 내용 또는 번역문
     */
    public static String handle(Context ctx, String cmd, String heard, String text) {
        Context app = ctx.getApplicationContext();
        SharedPreferences p = app.getSharedPreferences("hub", Context.MODE_PRIVATE);
        String kind = CrownText.kindOf(cmd);
        boolean note = CrownText.KIND_NOTE.equals(kind);
        String lang = note ? "" : CrownText.langOf(cmd, p.getString("crownLang", "영어"));
        boolean show = p.getBoolean("crownShow", true);
        WatchLink link = WatchLink.get(app);
        if (text == null || text.trim().isEmpty()) {
            link.log("크라운 " + (note ? "기록" : "번역") + ": 내용이 비어 있어 남기지 않음");
            return CrownText.shown(kind, lang, "", show);
        }
        text = text.trim();
        CrownText.Entry e = new CrownText.Entry(System.currentTimeMillis(), kind, lang, text, note ? "" : (heard == null ? "" : heard.trim()));
        boolean toList = p.getBoolean("crownList", true), toNoti = p.getBoolean("crownNotify", true),
                toClip = p.getBoolean("crownClip", false), toShare = p.getBoolean("crownShare", false);
        if (!toList && !toNoti && !toClip && !toShare) toList = true;   // 다 꺼져 있으면 잃어버리지 않게 목록에는 남김
        StringBuilder where = new StringBuilder();
        if (toList) where.append(CrownText.add(file(app), e) ? " 목록 O" : " 목록 X(저장 실패)");
        if (toClip) {
            try {
                ClipboardManager cm = (ClipboardManager) app.getSystemService(Context.CLIPBOARD_SERVICE);
                cm.setPrimaryClip(ClipData.newPlainText(note ? "기록" : "번역", text));
                where.append(" 클립보드 O");
            } catch (Exception ex) { where.append(" 클립보드 X(").append(ex.getMessage()).append(")"); }
        }
        if (toNoti || toShare) {
            try {
                notify(app, e, toShare);
                where.append(toShare ? " 알림 O(누르면 메모 앱으로)" : " 알림 O");
            } catch (Exception ex) { where.append(" 알림 X(").append(ex.getMessage()).append(")"); }
        }
        link.log("크라운 " + (note ? "기록" : "번역(" + lang + ")") + ": " + text.replace('\n', ' ') + " →" + where);
        return CrownText.shown(kind, lang, text, show);
    }

    public static Intent shareIntent(CrownText.Entry e) {
        Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, full(e));
        return Intent.createChooser(send, "메모 앱으로 넘기기").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    private static void notify(Context app, CrownText.Entry e, boolean share) {
        NotificationManager nm = (NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "크라운 기록·번역", NotificationManager.IMPORTANCE_DEFAULT));
        int id = 7000 + (int) (e.t / 1000 % 100000);
        Intent open = share ? shareIntent(e) : new Intent(app, CrownActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent pi = PendingIntent.getActivity(app, id, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        boolean note = CrownText.KIND_NOTE.equals(e.kind);
        Notification n = new Notification.Builder(app, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_watch)
                .setColor(0xFFFF6FA8)
                .setContentTitle(note ? "워치 기록" : "워치 번역 · " + e.lang)
                .setContentText(e.text)
                .setStyle(new Notification.BigTextStyle().bigText(full(e) + (share ? "\n\n눌러서 메모 앱으로 넘기기" : "")))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .setWhen(e.t)
                .build();
        nm.notify(id, n);
    }
}
