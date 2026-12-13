import io.github.hugdoublek.rw6hub.CrownText;
import java.io.File;
import java.util.List;

/** CrownText 시험 (PC): sh hub/tools/crowntest/run.sh */
public class T {
    static int bad = 0;
    static void ok(boolean c, String what) { if (!c) { bad++; System.out.println("X " + what); } }
    static void eq(Object a, Object b, String what) { ok(a == null ? b == null : a.equals(b), what + " — 나온 값 [" + a + "] 바란 값 [" + b + "]"); }

    public static void main(String[] x) throws Exception {
        // 1. 평소 답(예전과 같은 풀이)
        CrownText.Reply r = CrownText.parse("Q: 오늘 날씨 어때\nA: 맑고 10도예요.\n우산은 필요 없어요.");
        eq(r.q, "오늘 날씨 어때", "평소 Q"); eq(r.a, "맑고 10도예요.\n우산은 필요 없어요.", "평소 A"); eq(r.cmd, null, "평소 CMD 없음");
        eq(CrownText.kindOf(r.cmd), null, "평소는 기록·번역 아님");
        r = CrownText.parse("Q: 타이머 1분 45초\nA: 타이머를 맞췄어요.\nCMD: TIMER 105");
        eq(r.cmd, "TIMER 105", "타이머 CMD"); eq(CrownText.kindOf(r.cmd), null, "타이머는 기록·번역 아님"); eq(r.a, "타이머를 맞췄어요.", "타이머 A");
        r = CrownText.parse("그냥 답만 옴");
        eq(r.q, "", "형식 없는 답 Q"); eq(r.a, "그냥 답만 옴", "형식 없는 답 A");
        r = CrownText.parse(null); eq(r.a, "", "null 답");
        // 2. 기록
        r = CrownText.parse("Q: 메모 내일 세 시 치과\nA: 내일 세 시 치과\nCMD: NOTE");
        eq(CrownText.kindOf(r.cmd), "note", "기록 종류"); eq(r.a, "내일 세 시 치과", "기록 내용");
        eq(CrownText.shown("note", "", r.a, true), "기록: 내일 세 시 치과", "기록 화면(글 보이기)");
        eq(CrownText.shown("note", "", r.a, false), "기록해서 폰으로 보냈어요", "기록 화면(보냄만)");
        eq(CrownText.shown("note", "", "  ", true), "기록할 말이 들리지 않았어요", "빈 기록");
        r = CrownText.parse("Q: 메모 장보기\nA: 우유\n계란\n  CMD: note  ");
        eq(CrownText.kindOf(r.cmd), "note", "소문자·공백 CMD"); eq(r.a, "우유\n계란", "여러 줄 기록");
        // 3. 번역
        r = CrownText.parse("Q: 화장실이 어디예요\nA: Where is the restroom?\nCMD: TRANS 영어");
        eq(CrownText.kindOf(r.cmd), "trans", "번역 종류"); eq(CrownText.langOf(r.cmd, "중국어"), "영어", "번역 언어");
        eq(CrownText.langOf("TRANS", "중국어"), "중국어", "언어 없으면 기본");
        eq(CrownText.shown("trans", "영어", r.a, true), "Where is the restroom?", "번역 화면(글 보이기)");
        eq(CrownText.shown("trans", "영어", r.a, false), "번역해서 폰으로 보냈어요", "번역 화면(보냄만)");
        eq(CrownText.kindOf("NOTEBOOK"), null, "비슷한 낱말은 아님"); eq(CrownText.kindOf("VOICE OFF"), null, "VOICE 는 아님");
        // 4. 규칙 글
        String ai = CrownText.rules("ai", "영어"), note = CrownText.rules("note", "일본어"), tr = CrownText.rules("trans", "");
        ok(ai.contains("CMD: NOTE") && ai.contains("CMD: TRANS") && !ai.contains("모드'야"), "평소 규칙");
        ok(note.contains("기록 모드") && note.contains("일본어") && !note.contains("번역 모드"), "기록 모드 규칙");
        ok(tr.contains("번역 모드") && tr.contains("영어야"), "번역 모드 규칙(언어 비면 영어)");
        for (String s : new String[]{ai, note, tr}) for (char c : s.toCharArray()) ok(c != '\n', "규칙 글에 줄바꿈 없음");
        // 5. 목록 파일
        File f = new File(x[0], "crown/notes.txt");
        CrownText.clear(f);
        eq(CrownText.load(f).size(), 0, "없는 파일");
        String ugly = "첫 줄\n둘째\t탭 \\n 진짜 역슬래시 \\ 끝\r\n";
        ok(CrownText.add(f, new CrownText.Entry(1000, "note", "", ugly, "")), "붙이기 1");
        ok(CrownText.add(f, new CrownText.Entry(2000, "trans", "영어", "Hello", "안녕")), "붙이기 2");
        List<CrownText.Entry> l = CrownText.load(f);
        eq(l.size(), 2, "두 개"); eq(l.get(0).text, ugly.replace("\r", ""), "줄바꿈·탭·역슬래시가 그대로 돌아옴");
        eq(l.get(1).kind, "trans", "종류"); eq(l.get(1).lang, "영어", "언어"); eq(l.get(1).src, "안녕", "원문"); eq(l.get(1).t, 2000L, "시각");
        ok(CrownText.remove(f, 1000), "지우기"); ok(!CrownText.remove(f, 1000), "없는 것 지우기는 거짓");
        l = CrownText.load(f); eq(l.size(), 1, "하나 남음"); eq(l.get(0).t, 2000L, "남은 것");
        for (int i = 0; i < CrownText.MAX_KEEP + 5; i++) CrownText.add(f, new CrownText.Entry(5000 + i, "note", "", "n" + i, ""));
        l = CrownText.load(f); eq(l.size(), CrownText.MAX_KEEP, "최대 개수"); eq(l.get(l.size() - 1).text, "n" + (CrownText.MAX_KEEP + 4), "가장 새 것이 끝"); eq(l.get(0).text, "n5", "오래된 것부터 버림");
        // 깨진 줄은 건너뜀
        java.nio.file.Files.write(f.toPath(), "쓰레기\n123\tnote\t\t정상\t\nabc\tnote\t\tx\t\n".getBytes("UTF-8"));
        l = CrownText.load(f); eq(l.size(), 1, "깨진 줄 건너뜀"); eq(l.get(0).text, "정상", "정상 줄");
        CrownText.clear(f); eq(CrownText.load(f).size(), 0, "모두 지우기");
        System.out.println(bad == 0 ? "O 모두 통과" : "X 실패 " + bad + "개");
        if (bad != 0) System.exit(1);
    }
}
