package io.github.hugdoublek.rw6hub;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 크라운 음성 '기록·번역'의 글 다루기 (안드로이드 없이 도는 부분 — PC 에서 시험함: hub/tools/crowntest).
 *  - Gemini 답 풀기(Q:/A:/CMD:)
 *  - 기록·번역 규칙 글(프롬프트에 붙임)
 *  - 기록 목록 파일(한 줄 = 시각 \t 종류 \t 언어 \t 글 \t 원문, 줄바꿈·탭은 \n \t 로 바꿔 적음)
 */
public final class CrownText {
    private CrownText() {}

    /** 크라운 기본 동작 */
    public static final String MODE_AI = "ai", MODE_NOTE = "note", MODE_TRANS = "trans";
    public static final String KIND_NOTE = "note", KIND_TRANS = "trans";
    public static final int MAX_KEEP = 300;

    // ---------------- Gemini 답 풀기 ----------------

    public static final class Reply {
        public String q = "", a = "", cmd = null;
    }

    /** 'Q: … / A: … / CMD: …' 꼴의 답을 나눔. CMD 줄은 마지막 것 하나만 씀 */
    public static Reply parse(String reply) {
        Reply r = new Reply();
        if (reply == null) return r;
        StringBuilder rest = new StringBuilder();
        for (String line : reply.split("\n")) {
            String t = line.trim();
            if (t.startsWith("CMD:")) r.cmd = t.substring(4).trim();
            else rest.append(line).append('\n');
        }
        String body = rest.toString().trim();
        int ai = body.indexOf("A:");
        if (body.startsWith("Q:") && ai > 0) { r.q = body.substring(2, ai).trim(); r.a = body.substring(ai + 2).trim(); }
        else r.a = body;
        return r;
    }

    /** 명령이 기록·번역이면 종류(note/trans), 아니면 null */
    public static String kindOf(String cmd) {
        if (cmd == null) return null;
        String c = cmd.trim().toUpperCase(java.util.Locale.US);
        if (c.equals("NOTE") || c.startsWith("NOTE ")) return KIND_NOTE;
        if (c.equals("TRANS") || c.startsWith("TRANS ")) return KIND_TRANS;
        return null;
    }

    /** 'TRANS 영어' 의 언어 이름. 없으면 기본 언어 */
    public static String langOf(String cmd, String fallback) {
        if (cmd == null) return fallback;
        String c = cmd.trim();
        int sp = c.indexOf(' ');
        String l = sp < 0 ? "" : c.substring(sp + 1).trim();
        return l.isEmpty() ? fallback : l;
    }

    /** 워치 화면에 띄울 글. show=false 면 '보냄'만 */
    public static String shown(String kind, String lang, String text, boolean show) {
        boolean note = KIND_NOTE.equals(kind);
        if (text == null || text.trim().isEmpty()) return note ? "기록할 말이 들리지 않았어요" : "번역할 말이 들리지 않았어요";
        if (!show) return note ? "기록해서 폰으로 보냈어요" : "번역해서 폰으로 보냈어요";
        return note ? "기록: " + text.trim() : text.trim();
    }

    // ---------------- 프롬프트에 붙이는 규칙 ----------------

    public static String rules(String mode, String lang) {
        if (lang == null || lang.trim().isEmpty()) lang = "영어";
        String s = "기록과 번역 기능이 있어. "
                + "[기록] 사용자의 말이 '메모', '기록', '적어 줘', '받아 적어' 같은 말로 시작하면(예: '메모 내일 세 시 치과') 그 뒤의 내용을 기록해 달라는 거야. "
                + "그때 A에는 기록할 내용만 써: 시작 낱말('메모' 등)은 빼고, 들은 말을 그대로 받아 적되 맞춤법과 띄어쓰기만 바르게 하고, 답하거나 요약하거나 덧붙이지 마. 그리고 마지막 줄에 'CMD: NOTE'를 써. "
                + "[번역] 사용자의 말이 '번역'으로 시작하거나 어떤 언어로 옮겨 달라고 하면(예: '영어로 번역 화장실이 어디예요') 번역해 달라는 거야. "
                + "옮길 언어는 사용자가 말한 언어이고, 말하지 않았으면 " + lang.trim() + "야. 번역할 내용이 이미 그 언어로 되어 있으면 한국어로 옮겨. "
                + "그때 Q에는 번역할 원문만(번역해 달라는 말은 빼고) 쓰고, A에는 번역문만 쓰고(설명·발음·따옴표 없이), 마지막 줄에 'CMD: TRANS <옮긴 언어의 한국어 이름>'을 써(예: CMD: TRANS 영어). "
                + "기록이나 번역일 때는 2~4문장 제한을 지키지 말고 내용 전체를 써. ";
        if (MODE_NOTE.equals(mode)) {
            s += "지금은 '기록 모드'야: 번역해 달라는 말이나 '질문'으로 시작하는 말이 아니면, 사용자가 한 말 전체를 기록할 내용으로 다뤄(A에 받아 적고 CMD: NOTE). "
                    + "'질문'으로 시작하면 그 낱말을 빼고 평소처럼 답해. ";
        } else if (MODE_TRANS.equals(mode)) {
            s += "지금은 '번역 모드'야: 기록해 달라는 말이나 '질문'으로 시작하는 말이 아니면, 사용자가 한 말 전체를 번역할 내용으로 다뤄(CMD: TRANS). "
                    + "'질문'으로 시작하면 그 낱말을 빼고 평소처럼 답해. ";
        }
        return s;
    }

    // ---------------- 기록 목록 파일 ----------------

    public static final class Entry {
        public long t;
        public String kind = KIND_NOTE, lang = "", text = "", src = "";
        public Entry() {}
        public Entry(long t, String kind, String lang, String text, String src) {
            this.t = t; this.kind = kind; this.lang = lang == null ? "" : lang;
            this.text = text == null ? "" : text; this.src = src == null ? "" : src;
        }
    }

    static String esc(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\') b.append("\\\\");
            else if (c == '\n') b.append("\\n");
            else if (c == '\t') b.append("\\t");
            else if (c == '\r') { /* 버림 */ }
            else b.append(c);
        }
        return b.toString();
    }

    static String unesc(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char n = s.charAt(++i);
                b.append(n == 'n' ? '\n' : n == 't' ? '\t' : n);
            } else b.append(c);
        }
        return b.toString();
    }

    public static String toLine(Entry e) {
        return e.t + "\t" + esc(e.kind) + "\t" + esc(e.lang) + "\t" + esc(e.text) + "\t" + esc(e.src);
    }

    /** 깨진 줄이면 null */
    public static Entry fromLine(String line) {
        if (line == null) return null;
        String[] p = line.split("\t", -1);
        if (p.length < 4) return null;
        try {
            Entry e = new Entry();
            e.t = Long.parseLong(p[0].trim());
            e.kind = unesc(p[1]);
            e.lang = unesc(p[2]);
            e.text = unesc(p[3]);
            e.src = p.length > 4 ? unesc(p[4]) : "";
            return e;
        } catch (NumberFormatException ex) { return null; }
    }

    /** 오래된 것부터. 파일이 없으면 빈 목록 */
    public static synchronized List<Entry> load(File f) {
        List<Entry> out = new ArrayList<>();
        if (f == null || !f.isFile()) return out;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                Entry e = fromLine(line);
                if (e != null) out.add(e);
            }
        } catch (Exception ignored) {}
        return out;
    }

    private static boolean write(File f, List<Entry> list) {
        try {
            File dir = f.getParentFile();
            if (dir != null) dir.mkdirs();
            File tmp = new File(f.getPath() + ".tmp");
            try (Writer w = new OutputStreamWriter(new FileOutputStream(tmp), StandardCharsets.UTF_8)) {
                for (Entry e : list) w.write(toLine(e) + "\n");
            }
            if (f.exists() && !f.delete()) return false;
            return tmp.renameTo(f);
        } catch (Exception e) { return false; }
    }

    /** 맨 뒤에 붙이고 MAX_KEEP 개까지만 남김(오래된 것부터 버림) */
    public static synchronized boolean add(File f, Entry e) {
        List<Entry> list = load(f);
        list.add(e);
        while (list.size() > MAX_KEEP) list.remove(0);
        return write(f, list);
    }

    /** 시각이 같은 것 하나를 지움 */
    public static synchronized boolean remove(File f, long t) {
        List<Entry> list = load(f);
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).t == t) { list.remove(i); return write(f, list); }
        }
        return false;
    }

    public static synchronized void clear(File f) {
        if (f != null && f.exists()) f.delete();
    }
}
