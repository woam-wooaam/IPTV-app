package fr.moniptv;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.UiModeManager;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import fr.moniptv.core.Text;
import java.util.ArrayList;
import java.util.List;

/** Colours and small view builders shared by the screens. */
final class Ui {
    static final int BG = 0xFF10151F, PANEL = 0xFF18202E, CARD = 0xFF1E2838, LOGO = 0xFF2C384C, LINE = 0xFF33415A;
    static final int TEXT = 0xFFF1F4F9, MUTED = 0xFFA3AFC2, ACCENT = 0xFFFFC145, ON_ACCENT = 0xFF1B1503, REC = 0xFFF0483E, DONE = 0xFF6BD694;

    interface Pick<T> { void on(T value); }

    static final class Row {
        final String key, label, count;
        Row(String key, String label, String count) { this.key = key; this.label = label; this.count = count; }
    }

    private Ui() {}

    static int dp(Context c, float v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }

    static boolean isTv(Context c) {
        UiModeManager m = (UiModeManager) c.getSystemService(Context.UI_MODE_SERVICE);
        return m.getCurrentModeType() == Configuration.UI_MODE_TYPE_TELEVISION || !c.getPackageManager().hasSystemFeature("android.hardware.touchscreen");
    }

    static GradientDrawable shape(int color, int radius, int stroke, int strokeColor) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radius);
        if (stroke > 0) g.setStroke(stroke, strokeColor);
        return g;
    }

    /** Focus has to be obvious from a sofa: thick accent outline and lighter fill. */
    static StateListDrawable states(Context c, int normal, int radiusDp) {
        int r = dp(c, radiusDp);
        StateListDrawable d = new StateListDrawable();
        Drawable hot = shape(0xFF2E3C55, r, dp(c, 2.5f), ACCENT);
        d.addState(new int[] {android.R.attr.state_focused}, hot);
        d.addState(new int[] {android.R.attr.state_selected}, hot);
        d.addState(new int[] {android.R.attr.state_pressed}, shape(0xFF2E3C55, r, 0, 0));
        d.addState(new int[] {}, shape(normal, r, 0, 0));
        return d;
    }

    static TextView text(Context c, String s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return t;
    }

    static TextView line(Context c, String s, float sp, int color, boolean bold) {
        TextView t = text(c, s, sp, color, bold);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }

    static Drawable icon(Context c, int res, int color, int sizeDp) {
        Drawable d = c.getDrawable(res).mutate();
        d.setTint(color);
        d.setBounds(0, 0, dp(c, sizeDp), dp(c, sizeDp));
        return d;
    }

    static TextView button(Context c, String s, int icon, View.OnClickListener l) {
        TextView t = line(c, s, 15, TEXT, true);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setPadding(dp(c, 14), 0, dp(c, 14), 0);
        t.setMinHeight(dp(c, 48));
        t.setBackground(states(c, CARD, 12));
        t.setClickable(true);
        t.setFocusable(true);
        t.setOnClickListener(l);
        if (icon != 0) {
            t.setCompoundDrawablePadding(dp(c, 10));
            t.setCompoundDrawables(icon(c, icon, MUTED, 22), null, null, null);
        }
        return t;
    }

    static ImageView iconButton(Context c, int icon, String description, View.OnClickListener l) {
        ImageView v = new ImageView(c);
        v.setImageDrawable(c.getDrawable(icon));
        v.setImageTintList(ColorStateList.valueOf(TEXT));
        v.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        int p = dp(c, 12);
        v.setPadding(p, p, p, p);
        v.setContentDescription(description);
        v.setBackground(states(c, 0, 24));
        v.setClickable(true);
        v.setFocusable(true);
        v.setOnClickListener(l);
        return v;
    }

    static EditText field(Context c, String hint) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setTextSize(15);
        e.setTextColor(TEXT);
        e.setHintTextColor(MUTED);
        e.setSingleLine(true);
        e.setMinHeight(dp(c, 48));
        e.setPadding(dp(c, 14), 0, dp(c, 14), 0);
        e.setBackground(states(c, CARD, 12));
        return e;
    }

    static LinearLayout box(Context c, boolean vertical) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(vertical ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        return l;
    }

    static LinearLayout.LayoutParams lp(int w, int h, float weight) { return new LinearLayout.LayoutParams(w, h, weight); }

    static LinearLayout.LayoutParams margin(LinearLayout.LayoutParams p, int l, int t, int r, int b) {
        p.setMargins(l, t, r, b);
        return p;
    }

    abstract static class Typed implements TextWatcher {
        abstract void on(String s);
        @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
        @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
        @Override public void afterTextChanged(Editable e) { on(e.toString()); }
    }

    /** Searchable list for countries and categories. */
    static void pick(Activity a, String title, List<Row> rows, String current, Pick<String> done) {
        LinearLayout box = box(a, true);
        int p = dp(a, 16);
        box.setPadding(p, p, p, 0);
        EditText search = field(a, "Rechercher");
        ListView list = new ListView(a);
        list.setDivider(null);
        list.setSelector(android.R.color.transparent);
        List<Row> shown = new ArrayList<>(rows);
        BaseAdapter ad = new BaseAdapter() {
            @Override public int getCount() { return shown.size(); }
            @Override public Object getItem(int i) { return shown.get(i); }
            @Override public long getItemId(int i) { return i; }
            @Override public View getView(int i, View v, ViewGroup g) {
                LinearLayout l = (LinearLayout) v;
                if (l == null) {
                    l = box(a, false);
                    l.setGravity(Gravity.CENTER_VERTICAL);
                    l.setPadding(dp(a, 12), 0, dp(a, 12), 0);
                    l.setMinimumHeight(dp(a, 48));
                    l.setBackground(states(a, 0, 10));
                    l.addView(line(a, "", 16, TEXT, false), lp(0, -2, 1));
                    l.addView(line(a, "", 14, MUTED, false), margin(lp(-2, -2, 0), dp(a, 12), 0, 0, 0));
                }
                Row r = shown.get(i);
                TextView t = (TextView) l.getChildAt(0);
                t.setText(r.label);
                t.setTextColor(r.key.equals(current) ? ACCENT : TEXT);
                ((TextView) l.getChildAt(1)).setText(r.count);
                return l;
            }
        };
        list.setAdapter(ad);
        if (rows.size() > 12) box.addView(search, margin(lp(-1, -2, 0), 0, 0, 0, dp(a, 8)));
        box.addView(list, lp(-1, 0, 1));
        AlertDialog d = new AlertDialog.Builder(a).setTitle(title).setView(box).setNegativeButton("Fermer", null).create();
        list.setOnItemClickListener((g, v, i, id) -> {
            d.dismiss();
            done.on(shown.get(i).key);
        });
        search.addTextChangedListener(new Typed() {
            @Override void on(String s) {
                String q = Text.fold(s.trim());
                shown.clear();
                for (Row r : rows) if (q.isEmpty() || Text.fold(r.label).contains(q)) shown.add(r);
                ad.notifyDataSetChanged();
            }
        });
        d.show();
        for (int i = 0; i < rows.size(); i++) if (rows.get(i).key.equals(current)) list.setSelection(i);
        list.requestFocus();
    }

    /** Labels and actions side by side; used for every context menu. */
    static final class Menu {
        private final Activity a;
        private final String title;
        private final List<String> labels = new ArrayList<>();
        private final List<Runnable> actions = new ArrayList<>();

        Menu(Activity a, String title) { this.a = a; this.title = title; }

        Menu add(String label, Runnable r) {
            labels.add(label);
            actions.add(r);
            return this;
        }

        void show() {
            new AlertDialog.Builder(a).setTitle(title).setItems(labels.toArray(new String[0]), (d, i) -> actions.get(i).run()).show();
        }
    }

    interface Work { String run(Remux.Progress p) throws java.io.IOException; }

    /** Long work behind a dialog that can cancel it. done gets the text returned by the work, on the main thread, unless it failed. */
    static void busy(Activity a, String title, Work work, Pick<String> done) {
        LinearLayout box = box(a, true);
        int p = dp(a, 24);
        box.setPadding(p, p, p, p);
        android.widget.ProgressBar bar = new android.widget.ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        TextView text = text(a, "", 15, TEXT, false);
        text.setVisibility(View.GONE);
        box.addView(text, margin(lp(-1, -2, 0), 0, 0, 0, dp(a, 12)));
        box.addView(bar, lp(-1, -2, 0));
        java.util.concurrent.atomic.AtomicBoolean stop = new java.util.concurrent.atomic.AtomicBoolean();
        AlertDialog d = new AlertDialog.Builder(a).setTitle(title).setView(box).setNegativeButton("Annuler", null).create();
        d.setCanceledOnTouchOutside(false);
        d.setOnDismissListener(x -> stop.set(true));
        d.show();
        d.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        App.SLOW.execute(() -> {
            String r = null, e = null;
            try {
                r = work.run(new Remux.Progress() {
                    @Override public void on(int percent) { App.UI.post(() -> bar.setProgress(percent)); }
                    @Override public boolean cancelled() { return stop.get(); }
                    @Override public void say(String s) { App.UI.post(() -> { text.setText(s); text.setVisibility(View.VISIBLE); }); }
                });
            } catch (java.io.IOException | RuntimeException x) { e = Library.explain(x); }
            String result = r, problem = e;
            App.UI.post(() -> {
                if (!a.isDestroyed() && d.isShowing()) d.dismiss();
                if (problem != null) android.widget.Toast.makeText(App.me, problem, android.widget.Toast.LENGTH_LONG).show();
                else if (!a.isDestroyed()) done.on(result);
            });
        });
    }

    static void confirm(Activity a, String title, String message, String yes, Runnable r) {
        new AlertDialog.Builder(a).setTitle(title).setMessage(message).setPositiveButton(yes, (d, w) -> r.run()).setNegativeButton("Annuler", null).show();
    }

    static void chooseLength(Activity a, String title, Pick<Integer> done) {
        int[] min = {0, 30, 60, 90, 120, 180, 240};
        Menu m = new Menu(a, "Enregistrer " + title);
        for (int v : min) m.add(v == 0 ? "Jusqu'à l'arrêt" : v < 60 ? v + " min" : v / 60 + " h" + (v % 60 > 0 ? " " + v % 60 : ""), () -> done.on(v));
        m.show();
    }
}
