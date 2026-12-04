package io.github.hugdoublek.rw6hub;

import android.content.Context;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Lua 워치페이스의 '누르면 뜨는 화면'(걸음·심박·날씨)에 줄 자료. (0.98)
 * 워치페이스가 curl http://10.1.10.1/do/health, /do/weather2 로 물으면 짧은 글(줄마다 한 항목)로 답한다.
 * 기록은 '건강' 화면이 쓰는 것과 같은 것(워치에서 받아 둔 파일) — 파일이 많으면 읽는 데 시간이 걸리므로
 * 뒤에서 읽어 두고(캐시), 물음에는 가진 것을 바로 답한다. 처음엔 "wait".
 */
public final class FaceData {
    private FaceData() {}

    private static volatile String healthCache;
    private static volatile long healthAt, healthSyncSeen = -1;
    private static volatile boolean computing;

    /** /do/health 의 답. "wait" 또는 "ok fresh 0|1\n…" (fresh 0 = 곧 더 새것이 나옴 → 워치페이스가 몇 초 뒤 다시 물음) */
    public static String health(Context c) {
        final Context app = c.getApplicationContext();
        final Health hh = Health.get(app);
        long now = System.currentTimeMillis();
        long syncAt = hh.lastSyncAt();
        boolean stale = healthCache == null || now - healthAt > 30_000L || healthSyncSeen != syncAt;
        if (stale && !computing) {
            computing = true;
            final long seen = syncAt;
            new Thread(() -> {
                try {
                    String today = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
                    healthCache = healthText(Health.Days.load(hh), today, seen);
                    healthAt = System.currentTimeMillis();
                    healthSyncSeen = seen;
                } catch (Throwable ignored) {
                } finally { computing = false; }
            }, "face-health").start();
        }
        // 마지막 동기화가 3분보다 오래됐으면 지금 받기 시작(메인 스레드에서)
        boolean old = now - syncAt > 180_000L;
        if (old && !hh.isSyncing() && WatchLink.get(app).isReady())
            new android.os.Handler(android.os.Looper.getMainLooper()).post(hh::sync);
        String cache = healthCache;
        if (cache == null) return "wait";
        boolean fresh = !stale && !computing && !hh.isSyncing() && !old;
        return "ok fresh " + (fresh ? 1 : 0) + "\n" + cache;
    }

    /** 오늘 하루를 글로. (안드로이드 없이 PC 에서 시험할 수 있게 따로 둠) */
    public static String healthText(List<Health.Day> days, String today, long syncAt) {
        Health.Day d = null;
        for (Health.Day x : days) if (today.equals(x.date)) { d = x; break; }
        String sync = syncAt <= 0 ? "-" : new SimpleDateFormat("HH:mm", Locale.US).format(new Date(syncAt));
        if (d == null) return "none\nsync " + sync;
        StringBuilder b = new StringBuilder();
        b.append("date ").append(today.substring(5)).append('\n');
        b.append("steps ").append(Math.max(0, d.steps)).append(" kcal ").append(Math.max(0, d.calories)).append(" stand ").append(d.standHours).append('\n');
        b.append("hs ");
        for (int i = 0; i < 24; i++) b.append(i > 0 ? "," : "").append(Math.max(0, d.hourSteps[i]));
        b.append('\n');
        b.append("hr min ").append(d.hrMax > 0 && d.hrMin < 999 ? d.hrMin : 0).append(" max ").append(d.hrMax)
                .append(" rest ").append(Math.max(0, d.hrRest)).append(" avg ").append(Math.max(0, d.hrAvg())).append('\n');
        b.append("hh ");
        for (int i = 0; i < 24; i++) b.append(i > 0 ? "," : "").append(d.hourHrN[i] == 0 ? 0 : d.hourHrSum[i] / d.hourHrN[i]);
        b.append('\n');
        b.append("sync ").append(sync);
        return b.toString();
    }

    /** /do/weather2 의 답: 지금·오늘·며칠 예보. 받아 둔 날씨가 없으면 "none". */
    public static String weather(Context c) {
        try {
            String w = c.getSharedPreferences("hub", Context.MODE_PRIVATE).getString("wxCache", "");
            if (w.isEmpty()) return "none";
            org.json.JSONObject o = new org.json.JSONObject(w);
            org.json.JSONObject cur = o.getJSONObject("current"), d = o.getJSONObject("daily");
            org.json.JSONArray time = d.getJSONArray("time"), hi = d.getJSONArray("temperature_2m_max"),
                    lo = d.getJSONArray("temperature_2m_min"), code = d.getJSONArray("weather_code");
            StringBuilder b = new StringBuilder("ok\n");
            b.append("now ").append(Math.round(cur.optDouble("temperature_2m", 0))).append(" hum ").append(Math.max(0, cur.optInt("relative_humidity_2m", 0)))
                    .append(" wind ").append(Math.max(0, Math.round(cur.optDouble("wind_speed_10m", 0)))).append(" txt ").append(WatchWeather.wmoKo(cur.optInt("weather_code"))).append('\n');
            // 받아 둔 예보에서 오늘 날짜의 줄을 찾음(받은 지 하루 넘은 자료여도 날짜가 맞게)
            String today = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
            int t0 = 0;
            for (int i = 0; i < time.length(); i++) if (today.equals(time.optString(i))) { t0 = i; break; }
            b.append("today ").append(Math.round(hi.optDouble(t0, 0))).append(' ').append(Math.round(lo.optDouble(t0, 0))).append('\n');
            String[] week = { "일", "월", "화", "수", "목", "금", "토" };
            SimpleDateFormat in = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
            java.util.Calendar cal = java.util.Calendar.getInstance();
            for (int i = t0 + 1; i < time.length() && i <= t0 + 5; i++) {
                String day = time.optString(i);
                Date dt = in.parse(day);
                if (dt == null) continue;
                cal.setTime(dt);
                b.append("d ").append(day.substring(5).replace('-', '/')).append(' ').append(week[cal.get(java.util.Calendar.DAY_OF_WEEK) - 1]).append(' ')
                        .append(Math.round(hi.optDouble(i, 0))).append(' ').append(Math.round(lo.optDouble(i, 0))).append(' ').append(WatchWeather.wmoKo(code.optInt(i))).append('\n');
            }
            String at = cur.optString("time", "");
            b.append("at ").append(at.length() >= 16 ? at.substring(11, 16) : "-");
            return b.toString();
        } catch (Exception e) { return "none"; }
    }
}
