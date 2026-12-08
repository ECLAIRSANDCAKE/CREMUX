package com.termux.app.ai;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Typeface;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import androidx.annotation.NonNull;

import com.termux.app.ui.UiColors;
import com.termux.app.ui.UiPrefs;
import com.termux.R;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/** A searchable, tick-to-choose list of the files in one report category. Ticks are written straight into {@code picked}. */
final class ReportPicker {

    private ReportPicker() { }

    static void show(@NonNull final Activity a, @NonNull String title, @NonNull final File root,
                     @NonNull final List<OutputReport.Entry> all, @NonNull final Set<String> picked,
                     @NonNull final Runnable onChange) {
        final List<OutputReport.Entry> shown = new ArrayList<>(all);
        final Runnable[] refresh = new Runnable[1];

        final LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        final int pad = UiKit.dp(a, 16);
        box.setPadding(pad, UiKit.dp(a, 8), pad, 0);

        final EditText0 filter = new EditText0(a);
        box.addView(filter.view, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final TextView status = UiKit.small(a, "");
        box.addView(status);

        final ListView list = new ListView(a);
        list.setDividerHeight(0);
        final BaseAdapter adapter = new BaseAdapter() {
            @Override public int getCount() { return shown.size(); }
            @Override public Object getItem(int i) { return shown.get(i); }
            @Override public long getItemId(int i) { return i; }

            @Override
            public View getView(int i, View convert, ViewGroup parent) {
                LinearLayout row;
                CheckBox cb;
                TextView name;
                TextView sub;
                if (convert == null) {
                    row = new LinearLayout(a);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setPadding(0, UiKit.dp(a, 6), 0, UiKit.dp(a, 6));
                    cb = new CheckBox(a);
                    cb.setClickable(false);
                    cb.setFocusable(false);
                    row.addView(cb);
                    LinearLayout col = new LinearLayout(a);
                    col.setOrientation(LinearLayout.VERTICAL);
                    name = new TextView(a);
                    name.setTextSize(13);
                    name.setTypeface(Typeface.MONOSPACE);
                    name.setTextColor(UiColors.attr(a, R.attr.tx_text));
                    col.addView(name);
                    sub = new TextView(a);
                    sub.setTextSize(11);
                    sub.setTextColor(UiColors.attr(a, R.attr.tx_text_2));
                    sub.setMaxLines(2);
                    sub.setEllipsize(TextUtils.TruncateAt.END);
                    col.addView(sub);
                    row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                    row.setTag(new Object[]{cb, name, sub});
                } else {
                    row = (LinearLayout) convert;
                }
                Object[] t = (Object[]) row.getTag();
                cb = (CheckBox) t[0];
                name = (TextView) t[1];
                sub = (TextView) t[2];
                OutputReport.Entry e = shown.get(i);
                cb.setChecked(picked.contains(e.rel));
                name.setText(e.rel);
                sub.setText(OutputReport.size(e.size) + (e.why.isEmpty() ? "" : "  ·  " + e.why));
                return row;
            }
        };
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, pos, id) -> {
            OutputReport.Entry e = shown.get(pos);
            if (!picked.remove(e.rel)) picked.add(e.rel);
            adapter.notifyDataSetChanged();
            refresh[0].run();
            onChange.run();
        });
        box.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(a, 380)));

        final AtomicBoolean cancel = new AtomicBoolean(false);
        refresh[0] = () -> {
            int n = 0;
            for (OutputReport.Entry e : shown) if (picked.contains(e.rel)) n++;
            status.setText(shown.size() + " files shown · " + n + " ticked here · " + picked.size() + " ticked in total");
        };

        filter.view.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int x, int y, int z) { }
            @Override public void onTextChanged(CharSequence s, int x, int y, int z) { }
            @Override
            public void afterTextChanged(Editable s) {
                String q = s.toString().trim().toLowerCase(Locale.US);
                shown.clear();
                for (OutputReport.Entry e : all) {
                    if (q.isEmpty() || e.rel.toLowerCase(Locale.US).contains(q) || e.why.toLowerCase(Locale.US).contains(q)) shown.add(e);
                }
                adapter.notifyDataSetChanged();
                refresh[0].run();
            }
        });

        final AlertDialog dlg = new AlertDialog.Builder(a)
            .setTitle(title)
            .setView(box)
            .setPositiveButton("Done", null)
            .setNeutralButton("Tick shown", null)
            .setNegativeButton("Untick shown", null)
            .create();
        UiPrefs.show(a, dlg);
        // Set after show() so the buttons do not close the dialog.
        dlg.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
            for (OutputReport.Entry e : shown) picked.add(e.rel);
            adapter.notifyDataSetChanged();
            refresh[0].run();
            onChange.run();
        });
        dlg.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(v -> {
            for (OutputReport.Entry e : shown) picked.remove(e.rel);
            adapter.notifyDataSetChanged();
            refresh[0].run();
            onChange.run();
        });
        // "Search inside": the box filters names; this reads the files and keeps those that contain the text.
        TextView inside = UiKit.link(a, "Search inside the files for this text", v -> {
            final String q = filter.view.getText().toString().trim();
            if (q.length() < 2) return;
            status.setText("Searching…");
            cancel.set(false);
            final List<OutputReport.Entry> base = new ArrayList<>(all);
            new Thread(() -> {
                final List<OutputReport.Entry> hits = OutputReport.search(root, base, q, cancel);
                a.runOnUiThread(() -> {
                    if (a.isDestroyed() || !dlg.isShowing()) return;
                    shown.clear();
                    shown.addAll(hits);
                    adapter.notifyDataSetChanged();
                    refresh[0].run();
                    status.setText(status.getText() + " · contain \"" + q + "\"");
                });
            }, "cremux-report-search").start();
        });
        box.addView(inside, 2);
        dlg.setOnDismissListener(d -> cancel.set(true));
        refresh[0].run();
    }

    /** Small holder so the filter box is built the same way as the other inputs on the screen. */
    private static final class EditText0 {
        final android.widget.EditText view;

        EditText0(Activity a) {
            view = UiKit.edit(a, "Filter by name or reason (e.g. login)", InputType.TYPE_CLASS_TEXT);
            view.setSingleLine(true);
        }
    }
}
