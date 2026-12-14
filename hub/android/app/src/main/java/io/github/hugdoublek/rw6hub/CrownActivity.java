package io.github.hugdoublek.rw6hub;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

/** 크라운 '기록·번역' 설정과 받은 목록 (0.122) */
public class CrownActivity extends Activity {
    private static final int BG = 0xFF101114, CARD = 0xFF1C1E24, LINE = 0xFF2B2E37, TEXT = 0xFFF2F3F5, SUB = 0xFF9AA0AC, ACCENT = 0xFFFF6FA8;
    private static final String[] MODES = {CrownText.MODE_AI, CrownText.MODE_NOTE, CrownText.MODE_TRANS};
    private static final String[] MODE_NAMES = {"AI 답변 (말로 '메모…', '번역…' 하면 그 기능)", "기록 (말한 것을 그대로 받아 적기)", "번역 (말한 것을 번역하기)"};
    private static final String[] LANGS = {"영어", "중국어", "일본어", "스페인어", "프랑스어", "독일어", "베트남어", "태국어", "직접 입력…"};

    private SharedPreferences prefs;
    private TextView modeSub, langSub, listTitle;
    private LinearLayout listBox;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTitle("기록 · 번역");
        prefs = getSharedPreferences("hub", MODE_PRIVATE);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(8), dp(16), dp(24));
        root.setBackgroundColor(BG);

        LinearLayout c = card(root, "크라운을 길게 누르고 말하면");
        TextView help = label("어느 동작이든 말로 바꿀 수 있어요. \"메모 내일 세 시 치과\", \"영어로 번역 화장실이 어디예요\", 기록·번역이 기본일 때 \"질문 오늘 날씨\".", 13, SUB, false);
        help.setPadding(0, 0, 0, dp(6));
        c.addView(help);
        modeSub = row(c, "기본 동작", "", v -> pickMode());
        line(c);
        langSub = row(c, "번역 기본 언어", "", v -> pickLang());

        c = card(root, "폰에 남길 곳");
        toggle(c, "Mi Manager 목록", "이 화면 아래에 쌓임", "crownList", true);
        line(c);
        toggle(c, "폰 알림", "받자마자 알림에 글이 보임", "crownNotify", true);
        line(c);
        toggle(c, "클립보드에 복사", "바로 다른 앱에 붙여 넣기", "crownClip", false);
        line(c);
        toggle(c, "메모 앱으로 넘기기", "알림을 누르면 공유 창이 떠요 (알림이 함께 켜짐)", "crownShare", false);

        c = card(root, "워치 화면");
        toggle(c, "결과 글 보이기", "끄면 워치에는 '폰으로 보냈어요'만 떠요", "crownShow", true);

        c = card(root, null);
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        listTitle = label("받은 목록", 13, ACCENT, true);
        head.addView(listTitle, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        TextView clear = label("모두 지우기", 13, SUB, false);
        clear.setPadding(dp(10), dp(6), 0, dp(6));
        clear.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setMessage("받은 기록·번역을 모두 지울까요? 되돌릴 수 없어요.")
                .setPositiveButton("지우기", (d, w) -> { CrownText.clear(CrownNotes.file(this)); fill(); })
                .setNegativeButton("취소", null).show());
        head.addView(clear);
        c.addView(head);
        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        c.addView(listBox);

        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(BG);
        sv.addView(root);
        setContentView(sv);
    }

    @Override
    protected void onResume() {
        super.onResume();
        showPrefs();
        fill();
    }

    private void showPrefs() {
        String m = prefs.getString("crownMode", CrownText.MODE_AI);
        modeSub.setText(CrownText.MODE_NOTE.equals(m) ? "기록" : CrownText.MODE_TRANS.equals(m) ? "번역" : "AI 답변");
        langSub.setText(prefs.getString("crownLang", "영어") + " · 말할 때 \"일본어로 번역…\"처럼 바꿀 수 있어요");
    }

    private void pickMode() {
        String m = prefs.getString("crownMode", CrownText.MODE_AI);
        int cur = CrownText.MODE_NOTE.equals(m) ? 1 : CrownText.MODE_TRANS.equals(m) ? 2 : 0;
        new AlertDialog.Builder(this).setTitle("기본 동작")
                .setSingleChoiceItems(MODE_NAMES, cur, (d, w) -> {
                    prefs.edit().putString("crownMode", MODES[w]).apply();
                    d.dismiss();
                    showPrefs();
                }).setNegativeButton("취소", null).show();
    }

    private void pickLang() {
        new AlertDialog.Builder(this).setTitle("번역 기본 언어")
                .setItems(LANGS, (d, w) -> {
                    if (w < LANGS.length - 1) { prefs.edit().putString("crownLang", LANGS[w]).apply(); showPrefs(); return; }
                    EditText in = new EditText(this);
                    in.setHint("언어 이름 (예: 러시아어)");
                    LinearLayout box = new LinearLayout(this);
                    box.setPadding(dp(20), dp(8), dp(20), 0);
                    box.addView(in, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
                    new AlertDialog.Builder(this).setTitle("번역 기본 언어").setView(box)
                            .setPositiveButton("저장", (d2, w2) -> {
                                String s = in.getText().toString().trim();
                                if (!s.isEmpty()) { prefs.edit().putString("crownLang", s).apply(); showPrefs(); }
                            }).setNegativeButton("취소", null).show();
                }).show();
    }

    /** 받은 목록을 새로 그림 (새 것이 위) */
    private void fill() {
        listBox.removeAllViews();
        List<CrownText.Entry> all = CrownNotes.list(this);
        listTitle.setText("받은 목록 · " + all.size() + "개");
        if (all.isEmpty()) {
            TextView t = label("아직 없어요. 워치 크라운을 길게 누르고 \"메모 …\"라고 말해 보세요.", 13, SUB, false);
            t.setPadding(0, dp(8), 0, dp(4));
            listBox.addView(t);
            return;
        }
        for (int i = all.size() - 1; i >= 0; i--) {
            final CrownText.Entry e = all.get(i);
            if (i != all.size() - 1) line(listBox);
            LinearLayout r = new LinearLayout(this);
            r.setOrientation(LinearLayout.VERTICAL);
            r.setPadding(0, dp(10), 0, dp(10));
            boolean note = CrownText.KIND_NOTE.equals(e.kind);
            r.addView(label((note ? "기록" : "번역 · " + e.lang) + " · " + CrownNotes.when(e.t), 12, SUB, false));
            TextView body = label(e.text, 16, TEXT, false);
            body.setPadding(0, dp(3), 0, 0);
            r.addView(body);
            if (!note && !e.src.isEmpty()) {
                TextView src = label(e.src, 13, SUB, false);
                src.setPadding(0, dp(2), 0, 0);
                r.addView(src);
            }
            r.setOnClickListener(v -> itemMenu(e));
            listBox.addView(r);
        }
    }

    private void itemMenu(CrownText.Entry e) {
        new AlertDialog.Builder(this)
                .setItems(new String[]{"복사", "메모 앱으로 넘기기", "지우기"}, (d, w) -> {
                    if (w == 0) {
                        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                        cm.setPrimaryClip(ClipData.newPlainText("기록", e.text));
                        Toast.makeText(this, "복사했어요", Toast.LENGTH_SHORT).show();
                    } else if (w == 1) {
                        startActivity(CrownNotes.shareIntent(e));
                    } else {
                        CrownText.remove(CrownNotes.file(this), e.t);
                        fill();
                    }
                }).show();
    }

    // ---------------- 도우미 (첫 화면과 같은 모양) ----------------

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private TextView label(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private LinearLayout card(LinearLayout root, String title) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(CARD);
        bg.setCornerRadius(dp(18));
        c.setBackground(bg);
        c.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(14);
        root.addView(c, lp);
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

    private LinearLayout rowBase(String title, String sub, TextView[] subOut) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, dp(11), 0, dp(11));
        r.setMinimumHeight(dp(52));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(label(title, 16, TEXT, false));
        TextView s = label(sub, 13, SUB, false);
        s.setPadding(0, dp(2), 0, 0);
        texts.addView(s);
        subOut[0] = s;
        r.addView(texts, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        return r;
    }

    private TextView row(LinearLayout parent, String title, String sub, View.OnClickListener l) {
        TextView[] s = new TextView[1];
        LinearLayout r = rowBase(title, sub, s);
        TextView arrow = label("›", 22, SUB, false);
        arrow.setPadding(dp(10), 0, dp(2), 0);
        r.addView(arrow);
        r.setClickable(true);
        r.setOnClickListener(l);
        parent.addView(r);
        return s[0];
    }

    /** 켬/끔 줄: 설정 값(pref)에 바로 이어짐 */
    private void toggle(LinearLayout parent, String title, String sub, final String key, boolean def) {
        TextView[] s = new TextView[1];
        LinearLayout r = rowBase(title, sub, s);
        final Switch sw = new Switch(this);
        sw.setChecked(prefs.getBoolean(key, def));
        sw.setOnCheckedChangeListener((b, on) -> prefs.edit().putBoolean(key, on).apply());
        r.addView(sw);
        r.setOnClickListener(v -> sw.toggle());
        parent.addView(r);
    }
}
