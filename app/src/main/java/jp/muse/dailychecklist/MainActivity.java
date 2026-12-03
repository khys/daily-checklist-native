package jp.muse.dailychecklist;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.TimePickerDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.TimeZone;
import java.util.UUID;

public class MainActivity extends Activity {
    // ---------- model ----------
    static class TaskItem { String id, name; long checkedAt; }
    static class CheckList {
        String id, name, mode; // mode: "auto" | "manual"
        int resetMinutes = 4 * 60;
        long manualResetAt = 0;
        ArrayList<TaskItem> tasks = new ArrayList<>();
    }

    private static final int REQ_EXPORT = 1001;
    private static final int REQ_IMPORT = 1002;
    private static final int PRIMARY = Color.rgb(0, 121, 107);      // #00796B (teal)
    private static final int PRIMARY_DARK = Color.rgb(0, 105, 92);  // #00695C
    private static final int TEAL_PALE = Color.rgb(224, 242, 241);  // #E0F2F1
    private static final int CHIP_BG = Color.rgb(238, 243, 242);
    private static final int BG = Color.rgb(247, 248, 250);         // #F7F8FA
    private static final int CARD = Color.WHITE;
    private static final int TEXT_DARK = Color.rgb(33, 37, 41);
    private static final int TEXT_MUTED = Color.rgb(117, 117, 117);
    private static final int BORDER = Color.rgb(224, 228, 232); // #E0E4E8
    private static final int TRACK = Color.rgb(224, 230, 232);
    private static final int DANGER = Color.rgb(198, 40, 40);

    private ArrayList<CheckList> lists = new ArrayList<>();
    private String currentId = null;
    private boolean settingsOpen = false;
    private String pendingExport = null;

    private LinearLayout root, contentBox, settingsPanel;
    private TextView banner, countdownView;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final HashMap<String, Long> knownPeriods = new HashMap<>();
    private boolean ticking = false;
    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            checkCrossing(true);
            updateCountdown();
            handler.postDelayed(this, 1000);
        }
    };

    // ---------- lifecycle ----------
    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        load();
        if (lists.isEmpty()) {
            CheckList l = new CheckList();
            l.id = newId(); l.name = "寝る前"; l.mode = "auto"; l.resetMinutes = 4 * 60;
            lists.add(l); currentId = l.id; save();
        }
        if (current() == null) currentId = lists.get(0).id;
        buildUi();
        syncKnownPeriods();
        render();
    }

    @Override protected void onResume() {
        super.onResume();
        checkCrossing(true);
        if (!ticking) { ticking = true; handler.postDelayed(ticker, 1000); }
    }

    @Override protected void onPause() {
        super.onPause();
        ticking = false;
        handler.removeCallbacks(ticker);
    }

    // ---------- persistence ----------
    private SharedPreferences prefs() { return getSharedPreferences("daily_checklist", MODE_PRIVATE); }

    private void save() {
        try {
            JSONObject rootJ = new JSONObject();
            rootJ.put("currentId", currentId == null ? JSONObject.NULL : currentId);
            JSONArray arr = new JSONArray();
            for (CheckList l : lists) arr.put(listToJson(l));
            rootJ.put("lists", arr);
            prefs().edit().putString("data", rootJ.toString()).apply();
        } catch (Exception ignored) {}
    }

    private void load() {
        lists.clear();
        String s = prefs().getString("data", null);
        if (s == null) return;
        try {
            JSONObject rootJ = new JSONObject(s);
            currentId = rootJ.isNull("currentId") ? null : rootJ.optString("currentId", null);
            JSONArray arr = rootJ.getJSONArray("lists");
            for (int i = 0; i < arr.length(); i++) lists.add(listFromJson(arr.getJSONObject(i)));
        } catch (Exception e) { lists.clear(); }
    }

    private static JSONObject listToJson(CheckList l) throws Exception {
        JSONObject j = new JSONObject();
        j.put("id", l.id); j.put("name", l.name); j.put("mode", l.mode);
        j.put("resetMinutes", l.resetMinutes); j.put("manualResetAt", l.manualResetAt);
        JSONArray ta = new JSONArray();
        for (TaskItem t : l.tasks) {
            JSONObject tj = new JSONObject();
            tj.put("id", t.id); tj.put("name", t.name); tj.put("checkedAt", t.checkedAt);
            ta.put(tj);
        }
        j.put("tasks", ta);
        return j;
    }

    private static CheckList listFromJson(JSONObject j) {
        CheckList l = new CheckList();
        l.id = j.optString("id", newId());
        l.name = j.optString("name", "リスト");
        l.mode = "manual".equals(j.optString("mode", "auto")) ? "manual" : "auto";
        l.resetMinutes = j.optInt("resetMinutes", 4 * 60);
        if (l.resetMinutes < 0 || l.resetMinutes > 1439) l.resetMinutes = 4 * 60;
        l.manualResetAt = j.optLong("manualResetAt", 0);
        JSONArray ta = j.optJSONArray("tasks");
        if (ta != null) for (int i = 0; i < ta.length(); i++) {
            JSONObject tj = ta.optJSONObject(i);
            if (tj == null) continue;
            TaskItem t = new TaskItem();
            t.id = tj.optString("id", newId());
            t.name = tj.optString("name", "");
            t.checkedAt = tj.optLong("checkedAt", 0);
            if (!t.name.isEmpty()) l.tasks.add(t);
        }
        return l;
    }

    private static String newId() { return UUID.randomUUID().toString(); }
    private CheckList current() {
        for (CheckList l : lists) if (l.id.equals(currentId)) return l;
        return lists.isEmpty() ? null : lists.get(0);
    }

    private boolean isDone(CheckList l, TaskItem t, long now) {
        if ("manual".equals(l.mode)) return PeriodLogic.isDoneManual(t.checkedAt, l.manualResetAt);
        return PeriodLogic.isDoneAuto(t.checkedAt, now, l.resetMinutes, l.manualResetAt, TimeZone.getDefault());
    }

    // ---------- reset crossing detection ----------
    private void syncKnownPeriods() {
        knownPeriods.clear();
        long now = System.currentTimeMillis();
        for (CheckList l : lists) if ("auto".equals(l.mode))
            knownPeriods.put(l.id, PeriodLogic.periodStart(now, l.resetMinutes, TimeZone.getDefault()));
    }

    /** 期間が切り替わっていたら UI を更新しバナーを出す。戻り値: 切り替わりがあったか。 */
    private boolean checkCrossing(boolean animate) {
        long now = System.currentTimeMillis();
        CheckList crossed = null;
        for (CheckList l : lists) {
            if (!"auto".equals(l.mode)) continue;
            long ps = PeriodLogic.periodStart(now, l.resetMinutes, TimeZone.getDefault());
            Long known = knownPeriods.get(l.id);
            if (known == null) { knownPeriods.put(l.id, ps); continue; }
            if (known.longValue() != ps) { knownPeriods.put(l.id, ps); crossed = l; }
        }
        if (crossed != null && contentBox != null) {
            render();
            showBanner("『" + crossed.name + "』をリセットしました");
            if (animate && contentBox != null) {
                contentBox.setAlpha(0.25f); contentBox.setTranslationY(12f);
                contentBox.animate().alpha(1f).translationY(0f).setDuration(450).start();
            }
            return true;
        }
        return false;
    }

    private void showBanner(String msg) {
        if (banner == null) return;
        banner.setText(msg);
        banner.setVisibility(View.VISIBLE);
        banner.setAlpha(0f); banner.setTranslationY(-16f);
        banner.animate().alpha(1f).translationY(0f).setDuration(300).start();
        handler.postDelayed(() -> {
            if (banner != null) banner.animate().alpha(0f).setDuration(400)
                .withEndAction(() -> { if (banner != null) banner.setVisibility(View.GONE); }).start();
        }, 3600);
    }

    private void updateCountdown() {
        if (countdownView == null) return;
        CheckList l = current();
        if (l == null || !"auto".equals(l.mode)) return;
        long now = System.currentTimeMillis();
        long next = PeriodLogic.nextReset(now, l.resetMinutes, TimeZone.getDefault());
        long diff = Math.max(0, next - now);
        long h = diff / 3600000, m = (diff % 3600000) / 60000;
        countdownView.setText("次回リセット " + fmtTime(l.resetMinutes) + "（あと " + h + "時間" + m + "分）");
    }

    private static String fmtTime(int minutes) {
        return String.format("%02d:%02d", minutes / 60, minutes % 60);
    }

    // ---------- UI ----------
    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }

    private void buildUi() {
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);

        // flat white header with a teal accent bar (Material 3-like)
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBackgroundColor(Color.WHITE);
        header.setPadding(dp(18), dp(16), dp(18), dp(14));
        View accent = new View(this);
        accent.setBackground(roundRect(PRIMARY, 3));
        header.addView(accent, new LinearLayout.LayoutParams(dp(5), dp(30)));
        TextView title = new TextView(this);
        title.setText("デイリーチェックリスト");
        title.setTextSize(21); title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(TEXT_DARK);
        title.setPadding(dp(12), 0, 0, 0);
        header.addView(title);
        root.addView(header);
        // flat 1dp divider under the header
        View headerDivider = new View(this);
        headerDivider.setBackgroundColor(BORDER);
        root.addView(headerDivider, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));

        banner = new TextView(this);
        banner.setTextSize(15); banner.setTypeface(Typeface.DEFAULT_BOLD);
        banner.setTextColor(Color.WHITE); banner.setGravity(Gravity.CENTER);
        banner.setPadding(dp(12), dp(10), dp(12), dp(10));
        GradientDrawable bd = new GradientDrawable();
        bd.setColor(Color.rgb(255, 143, 0)); bd.setCornerRadius(dp(14));
        banner.setBackground(bd); banner.setVisibility(View.GONE);
        flatten(banner);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.setMargins(dp(12), dp(8), dp(12), 0);
        root.addView(banner, blp);

        ScrollView scroll = new ScrollView(this);
        contentBox = new LinearLayout(this);
        contentBox.setOrientation(LinearLayout.VERTICAL);
        contentBox.setPadding(dp(16), dp(14), dp(16), dp(24));
        scroll.addView(contentBox);
        root.addView(scroll, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // version footer (v1.4): always visible at the very bottom of the
        // screen so the installed version can be read off a screenshot.
        TextView versionFooter = new TextView(this);
        versionFooter.setText("DailyChecklist v1.4");
        versionFooter.setTextSize(11);
        versionFooter.setTextColor(TEXT_MUTED);
        versionFooter.setGravity(Gravity.CENTER);
        versionFooter.setPadding(0, dp(6), 0, dp(8));
        root.addView(versionFooter);
        setContentView(root);
    }

    // ---------- styling helpers (framework APIs only) ----------
    /** Kills every shadow source on a view (v1.3 root-cause fix).
     *  The app theme is android:Theme.Material.Light, whose button style
     *  (Widget.Material.Button) installs a StateListAnimator
     *  (@anim/button_state_list_anim_material) that animates a plain
     *  Button instance to elevation = @dimen/button_elevation_material
     *  (2dp) in its enabled base state — regardless of any custom background
     *  and regardless of the app never calling setElevation. That is why the
     *  v1.2 "remove all setElevation" pass changed nothing: there was nothing
     *  of the app's own left to remove; the elevation comes from the theme.
     *  The shadow is then drawn from the background drawable's outline, so it
     *  hugs the rounded pill/card edges. Nulling the animator and zeroing
     *  elevation/translationZ is the only reliable way to get a truly flat
     *  bordered look. Applied to every control and bordered container.
     *
     *  v1.4: even with flatten() applied to every Button factory, a soft
     *  shadow crescent still appeared along the bottom/right edges of
     *  ENABLED pill buttons on the user's Nothing Phone (2a), while
     *  disabled chips stayed flat. Rather than keep fighting the Button
     *  class (whose theme style, state list animators and vendor overlays
     *  can reintroduce elevation in device-specific ways), v1.4 removes
     *  android.widget.Button from the app's UI entirely: every tappable
     *  pill/chip is now a plain clickable TextView (see btn / smallBtn /
     *  tabChip below). A TextView has no Button theme style, no default
     *  elevation and no StateListAnimator, so there is no shadow source
     *  left to suppress. flatten() is still applied everywhere as
     *  belt-and-braces. */
    private static void flatten(View v) {
        v.setStateListAnimator(null);
        v.setElevation(0f);
        v.setTranslationZ(0f);
    }

    private GradientDrawable roundRect(int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color); g.setCornerRadius(dp((int) radiusDp));
        return g;
    }
    /** Flat card definition (v1.2): white fill + 1dp light border + rounded
     *  corners — replaces the old raised card look. */
    private GradientDrawable flatCard(float radiusDp) {
        GradientDrawable g = roundRect(CARD, radiusDp);
        g.setStroke(dp(1), BORDER);
        return g;
    }
    private Drawable rippleBg(int color, float radiusDp, int strokeColor) {
        GradientDrawable g = roundRect(color, radiusDp);
        if (strokeColor != 0) g.setStroke(dp(1), strokeColor);
        int ripple = (color == Color.WHITE || color == CHIP_BG)
            ? Color.argb(38, 0, 0, 0) : Color.argb(64, 255, 255, 255);
        return new RippleDrawable(ColorStateList.valueOf(ripple), g, null);
    }

    /** Tappable pill control. Deliberately a TextView, NOT a Button (v1.4):
     *  a TextView carries no Widget.Material.Button theme style, no default
     *  elevation and no StateListAnimator, so the soft drop-shadow crescent
     *  that kept appearing on enabled Buttons cannot occur at all.
     *  Click handling is identical (setOnClickListener makes it clickable);
     *  setEnabled(false) still blocks clicks, and callers apply the same
     *  muted alpha treatment for the disabled look as before. */
    private TextView btn(String text, boolean primary) {
        TextView b = new TextView(this);
        flatten(b);
        b.setText(text); b.setTextSize(14);
        b.setAllCaps(false);
        b.setGravity(Gravity.CENTER);
        b.setMinWidth(0); b.setMinHeight(dp(46));
        b.setPadding(dp(20), dp(10), dp(20), dp(10));
        if (primary) {
            b.setTextColor(Color.WHITE); b.setTypeface(Typeface.DEFAULT_BOLD);
            b.setBackground(rippleBg(PRIMARY, 23, 0));
        } else {
            b.setTextColor(TEXT_DARK);
            b.setBackground(rippleBg(Color.WHITE, 23, BORDER));
        }
        return b;
    }

    /** Compact pill chip used for the second-line task controls — fixed small size,
     *  so it can never steal width from the task title. TextView-based (v1.4),
     *  see btn() for why. */
    private TextView smallBtn(String text) { return smallBtn(text, false); }
    private TextView smallBtn(String text, boolean danger) {
        TextView b = new TextView(this);
        flatten(b);
        b.setText(text); b.setTextSize(13);
        b.setAllCaps(false);
        b.setGravity(Gravity.CENTER);
        b.setMinWidth(0); b.setMinHeight(0);
        b.setPadding(dp(14), dp(7), dp(14), dp(7));
        b.setTextColor(danger ? DANGER : Color.rgb(55, 71, 79));
        b.setBackground(rippleBg(CHIP_BG, 18, BORDER));
        return b;
    }

    /** List tab chip. TextView-based (v1.4), see btn() for why. */
    private TextView tabChip(String text, boolean selected) {
        TextView b = new TextView(this);
        flatten(b);
        b.setText(text); b.setTextSize(14);
        b.setAllCaps(false);
        b.setGravity(Gravity.CENTER);
        b.setMinWidth(0); b.setMinHeight(dp(40));
        b.setPadding(dp(18), dp(8), dp(18), dp(8));
        if (selected) {
            b.setTextColor(Color.WHITE); b.setTypeface(Typeface.DEFAULT_BOLD);
            b.setBackground(rippleBg(PRIMARY, 20, 0));
        } else {
            b.setTextColor(TEXT_DARK);
            b.setBackground(rippleBg(Color.WHITE, 20, BORDER));
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, dp(8), 0);
        b.setLayoutParams(lp);
        return b;
    }

    private void render() {
        if (contentBox == null) return;
        contentBox.removeAllViews();
        CheckList cur = current();
        if (cur == null) return;
        long now = System.currentTimeMillis();

        // --- tabs row ---
        LinearLayout tabRow = new LinearLayout(this);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        tabRow.setGravity(Gravity.CENTER_VERTICAL);
        HorizontalScrollView hscroll = new HorizontalScrollView(this);
        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        for (CheckList l : lists) {
            TextView tb = tabChip(l.name, l.id.equals(cur.id));
            tb.setOnClickListener(v -> { currentId = l.id; settingsOpen = false; save(); render(); });
            tabs.addView(tb);
        }
        TextView addList = tabChip("＋ リスト追加", false);
        addList.setOnClickListener(v -> promptAddList());
        tabs.addView(addList);
        hscroll.setHorizontalScrollBarEnabled(false);
        hscroll.addView(tabs);
        tabRow.addView(hscroll, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView settingsBtn = btn("リストの設定", false);
        settingsBtn.setMinHeight(dp(40));
        settingsBtn.setOnClickListener(v -> { settingsOpen = !settingsOpen; render(); });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.setMargins(dp(8), 0, 0, 0);
        tabRow.addView(settingsBtn, slp);
        contentBox.addView(tabRow);

        // --- settings panel (タブのすぐ下) ---
        settingsPanel = buildSettingsPanel(cur);
        settingsPanel.setVisibility(settingsOpen ? View.VISIBLE : View.GONE);
        contentBox.addView(settingsPanel);

        // --- progress ---
        int done = 0;
        for (TaskItem t : cur.tasks) if (isDone(cur, t, now)) done++;
        int total = cur.tasks.size(), remain = total - done;
        TextView prog = new TextView(this);
        prog.setTextSize(17); prog.setTypeface(Typeface.DEFAULT_BOLD);
        prog.setTextColor(TEXT_DARK);
        prog.setPadding(0, dp(16), 0, dp(8));
        prog.setText(total == 0 ? "タスクがありません。下から追加してください"
            : remain == 0 ? "全部できました 🎉（" + done + "/" + total + "）"
            : "あと " + remain + " 件（" + done + "/" + total + " 完了）");
        contentBox.addView(prog);

        // rounded custom progress bar (track + teal fill by weight)
        LinearLayout track = new LinearLayout(this);
        track.setOrientation(LinearLayout.HORIZONTAL);
        track.setBackground(roundRect(TRACK, 5));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(10));
        track.setLayoutParams(tlp);
        if (total > 0 && done > 0) {
            View fill = new View(this);
            fill.setBackground(roundRect(PRIMARY, 5));
            track.addView(fill, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, done));
        }
        if (total > 0 && done < total) {
            View rest = new View(this);
            track.addView(rest, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, total - done));
        }
        contentBox.addView(track);

        countdownView = new TextView(this);
        countdownView.setTextSize(13); countdownView.setTextColor(TEXT_MUTED);
        countdownView.setPadding(0, dp(4), 0, dp(2));
        if ("manual".equals(cur.mode)) countdownView.setText("手動リセットモード（自動では消えません）");
        contentBox.addView(countdownView);
        updateCountdown();

        if ("manual".equals(cur.mode)) {
            TextView mr = btn("今すぐリセット", true);
            mr.setOnClickListener(v -> confirmManualReset(cur));
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            mlp.setMargins(0, dp(6), 0, dp(2));
            contentBox.addView(mr, mlp);
        }

        // --- tasks ---
        for (int i = 0; i < cur.tasks.size(); i++) {
            final TaskItem t = cur.tasks.get(i);
            final int idx = i;
            boolean d = isDone(cur, t, now);
            // Two-line card: line 1 is checkbox + title ONLY, so the title always
            // gets the full card width (weight=1) and can never be squeezed into a
            // narrow column (the v1.0 vertical-text bug). Controls live on line 2.
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(16), dp(12), dp(16), dp(12));
            card.setBackground(flatCard(20));
            flatten(card);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.setMargins(0, dp(10), 0, 0);
            card.setLayoutParams(clp);

            LinearLayout line1 = new LinearLayout(this);
            line1.setOrientation(LinearLayout.HORIZONTAL);
            line1.setGravity(Gravity.CENTER_VERTICAL);

            CheckBox cb = new CheckBox(this);
            cb.setChecked(d); cb.setScaleX(1.4f); cb.setScaleY(1.4f);
            cb.setOnClickListener(v -> toggleTask(cur, t));
            line1.addView(cb, new LinearLayout.LayoutParams(dp(48), dp(48)));

            TextView name = new TextView(this);
            name.setText(t.name); name.setTextSize(18);
            name.setTextColor(TEXT_DARK);
            name.setPadding(dp(10), dp(6), 0, dp(6));
            if (d) { name.setPaintFlags(name.getPaintFlags() | Paint.STRIKE_THRU_TEXT_FLAG); name.setTextColor(TEXT_MUTED); }
            name.setOnClickListener(v -> toggleTask(cur, t));
            // weight=1 over the whole remaining width of line 1 — no siblings compete.
            line1.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            card.addView(line1);

            LinearLayout line2 = new LinearLayout(this);
            line2.setOrientation(LinearLayout.HORIZONTAL);
            line2.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams l2lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            l2lp.setMargins(0, dp(6), 0, 0);
            line2.setLayoutParams(l2lp);
            TextView up = smallBtn("↑ 上へ"); up.setEnabled(idx > 0); up.setAlpha(idx > 0 ? 1f : 0.35f);
            up.setOnClickListener(v -> { cur.tasks.remove(idx); cur.tasks.add(idx - 1, t); save(); render(); });
            TextView down = smallBtn("↓ 下へ"); down.setEnabled(idx < cur.tasks.size() - 1); down.setAlpha(idx < cur.tasks.size() - 1 ? 1f : 0.35f);
            down.setOnClickListener(v -> { cur.tasks.remove(idx); cur.tasks.add(idx + 1, t); save(); render(); });
            TextView edit = smallBtn("編集");
            edit.setOnClickListener(v -> promptRenameTask(cur, t));
            TextView del = smallBtn("削除", true);
            del.setOnClickListener(v -> confirmDeleteTask(cur, t));
            line2.addView(up);
            LinearLayout.LayoutParams chipGap = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            chipGap.setMargins(dp(8), 0, 0, 0);
            line2.addView(down, chipGap);
            line2.addView(edit, chipGap);
            line2.addView(del, chipGap);
            card.addView(line2);
            contentBox.addView(card);
        }

        // --- add task ---
        LinearLayout addRow = new LinearLayout(this);
        addRow.setOrientation(LinearLayout.HORIZONTAL);
        addRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        alp.setMargins(0, dp(18), 0, 0);
        addRow.setLayoutParams(alp);
        EditText input = new EditText(this);
        input.setHint("新しいタスク"); input.setTextSize(16); input.setSingleLine(true);
        input.setTextColor(TEXT_DARK);
        GradientDrawable ib = roundRect(Color.WHITE, 14); ib.setStroke(dp(1), BORDER);
        input.setBackground(ib);
        flatten(input);
        input.setPadding(dp(14), dp(12), dp(14), dp(12));
        input.setMinHeight(dp(48));
        addRow.addView(input, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView add = btn("追加", true);
        LinearLayout.LayoutParams addLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        addLp.setMargins(dp(10), 0, 0, 0);
        add.setLayoutParams(addLp);
        add.setOnClickListener(v -> {
            String s = input.getText().toString().trim();
            if (s.isEmpty()) { Toast.makeText(this, "タスク名を入力してください", Toast.LENGTH_SHORT).show(); return; }
            TaskItem t = new TaskItem(); t.id = newId(); t.name = s; t.checkedAt = 0;
            cur.tasks.add(t); save(); render();
        });
        addRow.addView(add);
        contentBox.addView(addRow);

        // --- export / import ---
        LinearLayout ioRow = new LinearLayout(this);
        ioRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ilp.setMargins(0, dp(22), 0, 0);
        ioRow.setLayoutParams(ilp);
        TextView exp = btn("エクスポート", false);
        exp.setOnClickListener(v -> startExport());
        TextView imp = btn("インポート", false);
        imp.setOnClickListener(v -> startImport());
        ioRow.addView(exp, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams impLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        impLp.setMargins(dp(10), 0, 0, 0);
        ioRow.addView(imp, impLp);
        contentBox.addView(ioRow);

        TextView note = new TextView(this);
        note.setTextSize(12); note.setTextColor(TEXT_MUTED);
        note.setPadding(0, dp(10), 0, 0);
        note.setText("データはこの端末内にだけ保存されます（Web版とは同期しません）。");
        contentBox.addView(note);
    }

    private LinearLayout buildSettingsPanel(CheckList cur) {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setPadding(dp(16), dp(14), dp(16), dp(16));
        p.setBackground(flatCard(20));
        flatten(p);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.setMargins(0, dp(10), 0, dp(4));
        p.setLayoutParams(plp);

        TextView head = new TextView(this);
        head.setText("リストの設定"); head.setTextSize(16); head.setTypeface(Typeface.DEFAULT_BOLD);
        head.setTextColor(TEXT_DARK);
        head.setPadding(0, 0, 0, dp(6));
        p.addView(head);

        // rename
        LinearLayout nameRow = new LinearLayout(this);
        nameRow.setOrientation(LinearLayout.HORIZONTAL); nameRow.setGravity(Gravity.CENTER_VERTICAL);
        EditText nameInput = new EditText(this);
        nameInput.setText(cur.name); nameInput.setTextSize(15); nameInput.setSingleLine(true);
        nameRow.addView(nameInput, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView saveName = smallBtn("名前を保存");
        saveName.setOnClickListener(v -> {
            String s = nameInput.getText().toString().trim();
            if (s.isEmpty()) { Toast.makeText(this, "リスト名を入力してください", Toast.LENGTH_SHORT).show(); return; }
            cur.name = s; save(); render();
            Toast.makeText(this, "名前を変更しました", Toast.LENGTH_SHORT).show();
        });
        nameRow.addView(saveName);
        p.addView(nameRow);

        // move left/right
        int pos = lists.indexOf(cur);
        LinearLayout moveRow = new LinearLayout(this);
        moveRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView left = smallBtn("← 左へ"); left.setEnabled(pos > 0);
        left.setOnClickListener(v -> { lists.remove(cur); lists.add(pos - 1, cur); save(); render(); });
        TextView right = smallBtn("右へ →"); right.setEnabled(pos < lists.size() - 1);
        right.setOnClickListener(v -> { lists.remove(cur); lists.add(pos + 1, cur); save(); render(); });
        moveRow.addView(left); moveRow.addView(right);
        p.addView(moveRow);

        // reset mode
        RadioGroup rg = new RadioGroup(this);
        rg.setOrientation(RadioGroup.HORIZONTAL);
        RadioButton auto = new RadioButton(this); auto.setText("自動リセット"); auto.setId(1);
        RadioButton manual = new RadioButton(this); manual.setText("手動リセット"); manual.setId(2);
        rg.addView(auto); rg.addView(manual);
        rg.check("manual".equals(cur.mode) ? 2 : 1);
        rg.setOnCheckedChangeListener((g, id) -> {
            cur.mode = (id == 2) ? "manual" : "auto";
            save(); syncKnownPeriods(); render();
        });
        p.addView(rg);

        // reset time
        TextView timeBtn = btn("リセット時刻: " + fmtTime(cur.resetMinutes), false);
        timeBtn.setEnabled("auto".equals(cur.mode));
        timeBtn.setOnClickListener(v -> new TimePickerDialog(this,
            (view, h, m) -> { cur.resetMinutes = h * 60 + m; save(); syncKnownPeriods(); render(); },
            cur.resetMinutes / 60, cur.resetMinutes % 60, true).show());
        p.addView(timeBtn);

        if ("manual".equals(cur.mode)) {
            TextView mr = btn("今すぐリセット", true);
            mr.setOnClickListener(v -> confirmManualReset(cur));
            p.addView(mr);
        }

        TextView delList = btn("このリストを削除", false);
        delList.setTextColor(DANGER);
        delList.setOnClickListener(v -> confirmDeleteList(cur));
        p.addView(delList);
        return p;
    }

    // ---------- actions ----------
    private void toggleTask(CheckList l, TaskItem t) {
        long now = System.currentTimeMillis();
        t.checkedAt = isDone(l, t, now) ? 0 : now;
        save(); render();
    }

    private void confirmManualReset(CheckList l) {
        new AlertDialog.Builder(this)
            .setTitle("リセットしますか？")
            .setMessage("『" + l.name + "』のチェックを全部外します。")
            .setPositiveButton("リセット", (d, w) -> {
                l.manualResetAt = System.currentTimeMillis();
                for (TaskItem t : l.tasks) t.checkedAt = 0;
                save(); render(); showBanner("『" + l.name + "』をリセットしました");
            })
            .setNegativeButton("キャンセル", null).show();
    }

    private void promptAddList() {
        EditText input = new EditText(this);
        input.setHint("リスト名"); input.setSingleLine(true);
        new AlertDialog.Builder(this).setTitle("リストを追加")
            .setView(input)
            .setPositiveButton("追加", (d, w) -> {
                String s = input.getText().toString().trim();
                if (s.isEmpty()) s = "新しいリスト";
                CheckList l = new CheckList();
                l.id = newId(); l.name = s; l.mode = "auto"; l.resetMinutes = 4 * 60;
                lists.add(l); currentId = l.id; save(); syncKnownPeriods(); render();
            })
            .setNegativeButton("キャンセル", null).show();
    }

    private void promptRenameTask(CheckList l, TaskItem t) {
        EditText input = new EditText(this);
        input.setText(t.name); input.setSingleLine(true);
        new AlertDialog.Builder(this).setTitle("タスク名を変更")
            .setView(input)
            .setPositiveButton("保存", (d, w) -> {
                String s = input.getText().toString().trim();
                if (!s.isEmpty()) { t.name = s; save(); render(); }
            })
            .setNegativeButton("キャンセル", null).show();
    }

    private void confirmDeleteTask(CheckList l, TaskItem t) {
        new AlertDialog.Builder(this).setTitle("タスクを削除")
            .setMessage("「" + t.name + "」を削除しますか？")
            .setPositiveButton("削除", (d, w) -> { l.tasks.remove(t); save(); render(); })
            .setNegativeButton("キャンセル", null).show();
    }

    private void confirmDeleteList(CheckList l) {
        if (lists.size() <= 1) {
            Toast.makeText(this, "最後のリストは削除できません", Toast.LENGTH_SHORT).show(); return;
        }
        new AlertDialog.Builder(this).setTitle("リストを削除")
            .setMessage("『" + l.name + "』とそのタスクを削除しますか？")
            .setPositiveButton("削除", (d, w) -> {
                lists.remove(l);
                if (l.id.equals(currentId)) currentId = lists.get(0).id;
                settingsOpen = false; save(); syncKnownPeriods(); render();
            })
            .setNegativeButton("キャンセル", null).show();
    }

    // ---------- export / import (SAF) ----------
    private void startExport() {
        try {
            JSONObject rootJ = new JSONObject();
            rootJ.put("app", "daily-checklist"); rootJ.put("version", 1);
            rootJ.put("exportedAt", System.currentTimeMillis());
            JSONArray arr = new JSONArray();
            for (CheckList l : lists) arr.put(listToJson(l));
            rootJ.put("lists", arr);
            pendingExport = rootJ.toString(2);
        } catch (Exception e) {
            Toast.makeText(this, "エクスポート用データの作成に失敗しました", Toast.LENGTH_LONG).show(); return;
        }
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/json");
        i.putExtra(Intent.EXTRA_TITLE, "daily-checklist-export.json");
        startActivityForResult(i, REQ_EXPORT);
    }

    private void startImport() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        startActivityForResult(i, REQ_IMPORT);
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (req == REQ_EXPORT) {
            try (OutputStream os = getContentResolver().openOutputStream(uri)) {
                os.write(pendingExport.getBytes(StandardCharsets.UTF_8));
                Toast.makeText(this, "エクスポートしました", Toast.LENGTH_SHORT).show();
            } catch (Exception e) {
                Toast.makeText(this, "エクスポートに失敗しました", Toast.LENGTH_LONG).show();
            }
        } else if (req == REQ_IMPORT) {
            try {
                StringBuilder sb = new StringBuilder();
                try (InputStream is = getContentResolver().openInputStream(uri);
                     BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                    String line; while ((line = br.readLine()) != null) sb.append(line);
                }
                JSONArray arr;
                String text = sb.toString().trim();
                if (text.startsWith("[")) arr = new JSONArray(text);
                else arr = new JSONObject(text).getJSONArray("lists");
                if (arr.length() == 0) throw new Exception("empty");
                int added = 0;
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject j = arr.getJSONObject(i);
                    if (!j.has("name") || !j.has("tasks")) throw new Exception("bad list");
                    CheckList l = listFromJson(j);
                    l.id = newId(); // 既存と衝突させず新規リストとして追加
                    for (TaskItem t : l.tasks) t.id = newId();
                    lists.add(l); added++;
                }
                save(); syncKnownPeriods(); render();
                Toast.makeText(this, added + " 件のリストをインポートしました", Toast.LENGTH_LONG).show();
            } catch (Exception e) {
                Toast.makeText(this, "インポートに失敗しました：ファイル形式が正しくありません", Toast.LENGTH_LONG).show();
            }
        }
    }
}
