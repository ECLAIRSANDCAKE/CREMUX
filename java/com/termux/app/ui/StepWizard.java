package com.termux.app.ui;

import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import androidx.annotation.DrawableRes;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.termux.R;

/**
 * Shared "one step at a time" flow: a numbered step bar on top, Back / Continue below, and the step
 * containers sliding in and out. The screen's layout must include {@code partial_wizard_top} and
 * {@code partial_wizard_bottom}. Black and white only: the current step is filled, finished steps are
 * outlined with a tick.
 */
public final class StepWizard {

    /** What the screen decides: which steps are open, and whether a job is running. */
    public interface Host {
        boolean isBusy();

        /** Whether the user may be on this step right now (steps before the current one are always fine). */
        boolean isReachable(int stage);

        /** Short reason shown above the buttons while the next step is locked; null or empty for none. */
        @Nullable String hintFor(int stage);
    }

    private final RedesignActivity mActivity;
    private final String[] mNames;
    private final String[] mNextLabels;
    private final LinearLayout[] mStages;
    private final Host mHost;
    private final ScrollView mScroll;

    private final TextView[] mDots;
    private final TextView[] mLabels;
    private final View[] mLines;
    private final TextView mBack;
    private final TextView mNext;
    private final TextView mHint;
    private int mStage = 0;
    // Optional action that takes the Back slot on the first step (where Back has nothing to go back to).
    private String mStartLabel;
    private int mStartIcon;
    private Runnable mStartAction;

    /**
     * @param names      One short title per step (the step bar).
     * @param nextLabels What the Continue button says on each step; the last one finishes the screen.
     * @param stages     One container per step, already added to the page; only the first stays visible.
     */
    public StepWizard(@NonNull RedesignActivity activity, @NonNull String[] names, @NonNull String[] nextLabels,
                      @NonNull LinearLayout[] stages, @Nullable ScrollView scroll, @NonNull Host host) {
        mActivity = activity;
        mNames = names;
        mNextLabels = nextLabels;
        mStages = stages;
        mScroll = scroll;
        mHost = host;
        int n = names.length;
        mDots = new TextView[n];
        mLabels = new TextView[n];
        mLines = new View[Math.max(0, n - 1)];

        LinearLayout bar = activity.findViewById(R.id.dc_stepper);
        int colWidth = n > 4 ? 50 : 56;
        for (int i = 0; i < n; i++) {
            final int stage = i;
            LinearLayout col = new LinearLayout(activity);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.CENTER_HORIZONTAL);
            col.setOnClickListener(v -> goTo(stage));

            TextView dot = new TextView(activity);
            dot.setGravity(Gravity.CENTER);
            dot.setTextSize(13);
            dot.setTypeface(Typeface.DEFAULT_BOLD);
            col.addView(dot, new LinearLayout.LayoutParams(dp(28), dp(28)));
            mDots[i] = dot;

            TextView name = new TextView(activity);
            name.setText(names[i]);
            name.setTextSize(11);
            name.setGravity(Gravity.CENTER);
            name.setSingleLine(true);
            LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            np.topMargin = dp(5);
            col.addView(name, np);
            mLabels[i] = name;

            bar.addView(col, new LinearLayout.LayoutParams(dp(colWidth), LinearLayout.LayoutParams.WRAP_CONTENT));
            if (i < n - 1) {
                View line = new View(activity);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(2), 1f);
                lp.setMargins(dp(2), dp(13), dp(2), 0);
                bar.addView(line, lp);
                mLines[i] = line;
            }
        }

        mBack = activity.findViewById(R.id.dc_nav_back);
        mNext = activity.findViewById(R.id.dc_nav_next);
        mHint = activity.findViewById(R.id.dc_nav_hint);
        mBack.setOnClickListener(v -> {
            if (mStage == 0 && mStartAction != null) mStartAction.run();
            else goTo(mStage - 1);
        });
        mNext.setOnClickListener(v -> {
            if (mStage >= mNames.length - 1) mActivity.finish();
            else goTo(mStage + 1);
        });
        snapTo(0);
    }

    public int stage() {
        return mStage;
    }

    /** Puts a tonal button (icon + label) in the Back slot while on the first step. Pass null to remove it. */
    public void setStartAction(@Nullable String label, @DrawableRes int icon, @Nullable Runnable action) {
        mStartLabel = label;
        mStartIcon = icon;
        mStartAction = action;
        refresh();
    }

    /** Back arrow / system back: step back if possible. Returns true when it handled the press. */
    public boolean onBack() {
        if (mStage > 0 && !mHost.isBusy()) {
            goTo(mStage - 1);
            return true;
        }
        return false;
    }

    private int dp(int v) {
        return Math.round(v * mActivity.getResources().getDisplayMetrics().density);
    }

    private static GradientDrawable circle(int fill, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(fill);
        d.setStroke(3, stroke);
        return d;
    }

    /** Repaints the step bar and buttons. Call it whenever something the host reports may have changed. */
    public void refresh() {
        int accent = UiColors.attr(mActivity, R.attr.tx_accent);
        int text = UiColors.attr(mActivity, R.attr.tx_text);
        int muted = UiColors.attr(mActivity, R.attr.tx_text_2);
        int surface = UiColors.attr(mActivity, R.attr.tx_surface_2);
        int stroke = UiColors.attr(mActivity, R.attr.tx_stroke);
        int onAccent = mActivity.getResources().getColor(R.color.tx_on_accent);
        int n = mNames.length;
        for (int i = 0; i < n; i++) {
            TextView dot = mDots[i];
            if (i == mStage) {
                dot.setBackground(circle(accent, accent));
                dot.setTextColor(onAccent);
                dot.setText(String.valueOf(i + 1));
            } else if (i < mStage) {
                dot.setBackground(circle(0x00000000, accent));
                dot.setTextColor(accent);
                dot.setText("✓");
            } else {
                dot.setBackground(circle(surface, stroke));
                dot.setTextColor(muted);
                dot.setText(String.valueOf(i + 1));
            }
            dot.setAlpha(i <= mStage || mHost.isReachable(i) ? 1f : 0.5f);
            mLabels[i].setTextColor(i == mStage ? text : muted);
            mLabels[i].setTypeface(i == mStage ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            if (i < mLines.length) mLines[i].setBackgroundColor(i < mStage ? accent : stroke);
        }

        boolean busy = mHost.isBusy();
        boolean startSlot = mStage == 0 && mStartAction != null;
        mBack.setVisibility(mStage > 0 || startSlot ? View.VISIBLE : View.INVISIBLE);
        mBack.setText(startSlot ? mStartLabel : "Back");
        mBack.setCompoundDrawablesWithIntrinsicBounds(startSlot ? mStartIcon : 0, 0, 0, 0);
        mBack.setCompoundDrawablePadding(startSlot ? dp(8) : 0);
        androidx.core.widget.TextViewCompat.setCompoundDrawableTintList(mBack, android.content.res.ColorStateList.valueOf(text));
        mBack.setEnabled(!busy);
        mBack.setAlpha(busy ? 0.4f : 1f);
        mNext.setText(mNextLabels[mStage]);
        boolean last = mStage == n - 1;
        boolean canGo = !busy && (last || mHost.isReachable(mStage + 1));
        mNext.setEnabled(canGo);
        mNext.setAlpha(canGo ? 1f : 0.4f);

        String hint = busy ? "Working… you can leave this step once it finishes" : (canGo ? null : mHost.hintFor(mStage));
        if (hint == null) hint = "";
        mHint.setText(hint);
        mHint.setVisibility(hint.isEmpty() ? View.GONE : View.VISIBLE);
    }

    /** Jumps to a step with no animation (page reset or restore). */
    public void snapTo(int stage) {
        mStage = stage;
        for (int i = 0; i < mStages.length; i++) {
            mStages[i].animate().cancel();
            mStages[i].setAlpha(1f);
            mStages[i].setTranslationX(0f);
            mStages[i].setVisibility(i == stage ? View.VISIBLE : View.GONE);
        }
        refresh();
    }

    /** Slides to another step. Blocked while a job runs and while the step is still locked. */
    public void goTo(final int stage) {
        if (stage == mStage || stage < 0 || stage >= mStages.length) return;
        if (mHost.isBusy()) {
            Toast.makeText(mActivity, "Finish or stop the current job first.", Toast.LENGTH_SHORT).show();
            return;
        }
        if (stage > mStage && !mHost.isReachable(stage)) {
            String why = mHost.hintFor(mStage);
            Toast.makeText(mActivity, why == null || why.isEmpty() ? "Finish this step first." : why,
                Toast.LENGTH_SHORT).show();
            return;
        }
        final float dx = dp(20) * (stage > mStage ? 1 : -1);
        mStage = stage;
        refresh();
        View outgoing = null;
        for (int i = 0; i < mStages.length; i++) {
            mStages[i].animate().cancel();
            if (i != stage && mStages[i].getVisibility() == View.VISIBLE) outgoing = mStages[i];
        }
        if (outgoing == null) {
            reveal(dx);
            return;
        }
        outgoing.animate().alpha(0f).translationX(-dx).setDuration(Motion.dur(90, 70))
            .setInterpolator(Motion.LEAVE).withLayer().withEndAction(() -> reveal(dx)).start();
    }

    private void reveal(float dx) {
        for (int i = 0; i < mStages.length; i++) {
            LinearLayout st = mStages[i];
            st.animate().cancel();
            st.setAlpha(1f);
            st.setTranslationX(0f);
            st.setVisibility(i == mStage ? View.VISIBLE : View.GONE);
        }
        LinearLayout cur = mStages[mStage];
        cur.setAlpha(0f);
        cur.setTranslationX(dx);
        cur.animate().alpha(1f).translationX(0f).setDuration(Motion.dur(260, 170))
            .setInterpolator(Motion.ENTER).withLayer().start();
        if (mScroll != null) mScroll.scrollTo(0, 0);
    }

    /** The centred icon + title + one-line subtitle that opens every step, so the page never feels bare. */
    @NonNull
    public static View header(@NonNull RedesignActivity a, @DrawableRes int icon, @NonNull String title,
                              @NonNull String subtitle) {
        float d = a.getResources().getDisplayMetrics().density;
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(0, Math.round(8 * d), 0, Math.round(18 * d));

        ImageView tile = new ImageView(a);
        tile.setImageResource(icon);
        tile.setColorFilter(UiColors.attr(a, R.attr.tx_text));
        tile.setBackgroundResource(R.drawable.bg_card);
        int pad = Math.round(20 * d);
        tile.setPadding(pad, pad, pad, pad);
        box.addView(tile, new LinearLayout.LayoutParams(Math.round(72 * d), Math.round(72 * d)));

        TextView t = new TextView(a);
        t.setText(title);
        t.setTextSize(22);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setGravity(Gravity.CENTER);
        t.setTextColor(UiColors.attr(a, R.attr.tx_text));
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tp.topMargin = Math.round(14 * d);
        box.addView(t, tp);

        TextView st = new TextView(a);
        st.setText(subtitle);
        st.setTextSize(14);
        st.setGravity(Gravity.CENTER);
        st.setTextColor(UiColors.attr(a, R.attr.tx_text_2));
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        sp.topMargin = Math.round(4 * d);
        box.addView(st, sp);
        return box;
    }
}
