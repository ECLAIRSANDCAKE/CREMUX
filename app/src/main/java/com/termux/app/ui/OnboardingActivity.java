package com.termux.app.ui;

import android.Manifest;
import android.animation.ObjectAnimator;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.LinearInterpolator;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.viewpager.widget.PagerAdapter;
import androidx.viewpager.widget.ViewPager;

import com.termux.R;
import com.termux.shared.termux.TermuxConstants;

import java.io.File;

/**
 * First-run walkthrough: Intro, Advanced features, Setup. Shown once on a fresh install; every page has
 * Previous, Skip and Next/Get started below it.
 */
public class OnboardingActivity extends RedesignActivity {

    private static final String KEY_DONE = "onboarding_done";
    private static final int PAGE_COUNT = 3;
    private static final int REQ_STORAGE = 4101;

    private ViewPager mPager;
    private TextView mPrevious;
    private TextView mNext;
    private LinearLayout mDots;

    private SetupRow mStorageRow;
    private SetupRow mBatteryRow;
    private SetupRow mEnvRow;

    /** True once the walkthrough has been finished or skipped. */
    public static boolean isDone(@NonNull Context c) {
        return UiPrefs.getBoolean(c, KEY_DONE, false);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_onboarding);

        mPager = findViewById(R.id.onboarding_pager);
        mPrevious = findViewById(R.id.btn_previous);
        mNext = findViewById(R.id.btn_next);
        mDots = findViewById(R.id.onboarding_dots);

        mPager.setAdapter(new Adapter());
        mPager.setOffscreenPageLimit(PAGE_COUNT);
        mPager.setPageMargin(dp(4));
        final boolean smooth = Motion.isSmooth();
        mPager.setPageTransformer(false, (page, position) -> {
            float abs = Math.abs(position);
            if (abs >= 1f) { // fully off screen: park it cheaply, no per-frame work
                page.setAlpha(smooth ? 0.55f : 1f);
                return;
            }
            if (smooth) {
                // Gentle scale + fade as cards slide past each other (120Hz can afford it).
                float scale = 1f - 0.06f * abs;
                page.setScaleX(scale);
                page.setScaleY(scale);
                page.setAlpha(1f - 0.45f * abs);
            }
            // Parallax on the hero is only a translation, cheap enough for 60Hz low-end devices too.
            View hero = page.findViewById(R.id.hero_icon_box);
            if (hero != null) hero.setTranslationX(-position * page.getWidth() * 0.18f);
        });
        mPager.addOnPageChangeListener(new ViewPager.SimpleOnPageChangeListener() {
            @Override public void onPageSelected(int position) { updateControls(position); }
        });

        buildDots();
        mPrevious.setOnClickListener(v -> {
            int i = mPager.getCurrentItem();
            if (i > 0) mPager.setCurrentItem(i - 1, true);
        });
        mNext.setOnClickListener(v -> {
            int i = mPager.getCurrentItem();
            if (i < PAGE_COUNT - 1) mPager.setCurrentItem(i + 1, true);
            else finishOnboarding();
        });
        findViewById(R.id.btn_skip).setOnClickListener(v -> finishOnboarding());
        updateControls(0);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshSetupState();
    }

    @Override
    public void onBackPressed() {
        int i = mPager.getCurrentItem();
        if (i > 0) mPager.setCurrentItem(i - 1, true);
        else super.onBackPressed();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        refreshSetupState();
    }

    private void finishOnboarding() {
        UiPrefs.setBoolean(this, KEY_DONE, true);
        // Opened from Home's first launch, so Home is not on the stack any more: bring it back.
        startActivity(new Intent(this, DashboardActivity.class));
        finish();
    }

    // ----- controls -----

    private void buildDots() {
        mDots.removeAllViews();
        for (int i = 0; i < PAGE_COUNT; i++) {
            View dot = new View(this);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(8), dp(8));
            lp.setMargins(dp(4), 0, dp(4), 0);
            dot.setLayoutParams(lp);
            mDots.addView(dot);
        }
    }

    private void updateControls(int position) {
        for (int i = 0; i < mDots.getChildCount(); i++) {
            View dot = mDots.getChildAt(i);
            boolean on = i == position;
            dot.setBackgroundResource(on ? R.drawable.bg_onboard_dot_on : R.drawable.bg_onboard_dot_off);
            ViewGroup.LayoutParams lp = dot.getLayoutParams();
            lp.width = dp(on ? 24 : 8);
            dot.setLayoutParams(lp);
        }
        // Previous stays in place on the first page so the row doesn't shift; it just can't be used.
        mPrevious.setEnabled(position > 0);
        mPrevious.setAlpha(position > 0 ? 1f : 0.4f);
        mNext.setText(position == PAGE_COUNT - 1 ? "Get started" : "Next");
    }

    // ----- pages -----

    private final class Adapter extends PagerAdapter {
        @Override public int getCount() { return PAGE_COUNT; }

        @Override public boolean isViewFromObject(@NonNull View view, @NonNull Object object) { return view == object; }

        @NonNull
        @Override
        public Object instantiateItem(@NonNull ViewGroup container, int position) {
            View page = LayoutInflater.from(container.getContext()).inflate(R.layout.onboarding_page, container, false);
            switch (position) {
                case 0: bindIntro(page); break;
                case 1: bindFeatures(page); break;
                default: bindSetup(page); break;
            }
            container.addView(page);
            return page;
        }

        @Override
        public void destroyItem(@NonNull ViewGroup container, int position, @NonNull Object object) {
            container.removeView((View) object);
        }
    }

    private void bindHero(View page, @DrawableRes int icon, int heightDp) {
        page.findViewById(R.id.hero).getLayoutParams().height = dp(heightDp);
        ((ImageView) page.findViewById(R.id.hero_icon)).setImageResource(icon);
        // Endless idle motion keeps the GPU busy every frame, so only run it where there is headroom.
        if (!Motion.isSmooth()) {
            page.findViewById(R.id.hero_glow).setAlpha(0.8f);
            return;
        }
        spin(page.findViewById(R.id.hero_ring_1), 18000);
        spin(page.findViewById(R.id.hero_ring_2), 26000);
        ObjectAnimator pulse = ObjectAnimator.ofFloat(page.findViewById(R.id.hero_glow), View.ALPHA, 0.55f, 1f);
        pulse.setDuration(2400);
        pulse.setRepeatMode(ObjectAnimator.REVERSE);
        pulse.setRepeatCount(ObjectAnimator.INFINITE);
        pulse.start();
    }

    private static void spin(View v, long durationMs) {
        // Rings are circles, so rotation is invisible; make them breathe instead.
        ObjectAnimator a = ObjectAnimator.ofFloat(v, View.SCALE_X, 0.92f, 1.08f);
        ObjectAnimator b = ObjectAnimator.ofFloat(v, View.SCALE_Y, 0.92f, 1.08f);
        for (ObjectAnimator o : new ObjectAnimator[]{a, b}) {
            o.setDuration(durationMs / 6);
            o.setRepeatMode(ObjectAnimator.REVERSE);
            o.setRepeatCount(ObjectAnimator.INFINITE);
            o.setInterpolator(new LinearInterpolator());
            o.start();
        }
    }

    private void bindText(View page, String kicker, String title, String body) {
        TextView kickerView = page.findViewById(R.id.page_kicker);
        kickerView.setText(kicker);
        kickerView.setLetterSpacing(0.12f);
        ((TextView) page.findViewById(R.id.page_title)).setText(title);
        ((TextView) page.findViewById(R.id.page_body)).setText(body);
    }

    private void bindIntro(View page) {
        bindHero(page, R.drawable.ic_brand, 250);
        bindText(page, "Welcome", "Crémux",
            "A reverse-engineering workbench in your pocket. Decompile APKs, edit them, rebuild and sign "
                + "them, all on your phone.");
        ViewGroup rows = page.findViewById(R.id.rows);
        addRow(rows, R.drawable.ic_prompt, "Decompile", "jadx, apktool, radare2 and more, ready in one tap");
        addRow(rows, R.drawable.ic_bolt, "Rebuild and sign", "Edit, rebuild and install your own APKs");
        addRow(rows, R.drawable.ic_lock, "Real Linux underneath", "Full terminal, git and packages when you need them");
    }

    private void bindFeatures(View page) {
        bindHero(page, R.drawable.ic_bolt, 150);
        bindText(page, "Advanced", "Go beyond the shell",
            "Everything you need to take an app apart and put it back together.");
        ViewGroup rows = page.findViewById(R.id.rows);
        addRow(rows, R.drawable.ic_bolt, "AI Assistant", "Chat with an agent that can run commands for you");
        addRow(rows, R.drawable.ic_code, "REAPER", "Decompile and inspect APKs");
        addRow(rows, R.drawable.ic_wrench, "Rebuild & Sign", "Rebuild modified projects and sign them");
        addRow(rows, R.drawable.ic_sync, "GitHub Sync", "Push, pull and watch workflow runs");
    }

    private void bindSetup(View page) {
        bindHero(page, R.drawable.ic_tune, 150);
        bindText(page, "Setup", "Get ready",
            "A few quick steps. You can skip any of them and come back later from Settings.");
        ViewGroup rows = page.findViewById(R.id.rows);
        mStorageRow = new SetupRow(addRow(rows, R.drawable.ic_folder, "File access",
            "Read and write your shared storage"), "Allow", v -> requestStorage());
        mBatteryRow = new SetupRow(addRow(rows, R.drawable.ic_foreground, "Run in background",
            "Keep long tasks alive when the screen is off"), "Allow", v -> requestBattery());
        mEnvRow = new SetupRow(addRow(rows, R.drawable.ic_download, "Install environment",
            "Open the terminal once to finish the first-run install"), "Open", v -> TerminalCommands.openTerminal(this));
        refreshSetupState();
    }

    private View addRow(ViewGroup parent, @DrawableRes int icon, String title, String subtitle) {
        View row = LayoutInflater.from(this).inflate(R.layout.onboarding_row, parent, false);
        ((ImageView) row.findViewById(R.id.row_icon)).setImageResource(icon);
        ((TextView) row.findViewById(R.id.row_title)).setText(title);
        ((TextView) row.findViewById(R.id.row_subtitle)).setText(subtitle);
        parent.addView(row);
        return row;
    }

    /** A setup row whose trailing control is an action button, replaced by a check once it is done. */
    private static final class SetupRow {
        final TextView action;
        final View done;

        SetupRow(View row, String label, View.OnClickListener click) {
            action = row.findViewById(R.id.row_action);
            done = row.findViewById(R.id.row_done);
            action.setText(label);
            action.setOnClickListener(click);
        }

        void setDone(boolean isDone) {
            action.setVisibility(isDone ? View.GONE : View.VISIBLE);
            done.setVisibility(isDone ? View.VISIBLE : View.GONE);
        }
    }

    // ----- setup actions -----

    private void refreshSetupState() {
        if (mStorageRow != null) mStorageRow.setDone(hasStorage());
        if (mBatteryRow != null) mBatteryRow.setDone(hasBatteryExemption());
        if (mEnvRow != null) mEnvRow.setDone(new File(TermuxConstants.TERMUX_PREFIX_DIR_PATH + "/bin/login").exists());
    }

    private boolean hasStorage() {
        if (Build.VERSION.SDK_INT >= 30) return Environment.isExternalStorageManager();
        return checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestStorage() {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
            } catch (Exception e) {
                try {
                    startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
                } catch (Exception e2) {
                    Toast.makeText(this, "Open Settings > Apps > Crémux > Permissions", Toast.LENGTH_LONG).show();
                }
            }
        } else if (Build.VERSION.SDK_INT >= 23) {
            requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE,
                Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_STORAGE);
        }
    }

    private boolean hasBatteryExemption() {
        if (Build.VERSION.SDK_INT < 23) return true;
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        return pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
    }

    private void requestBattery() {
        if (Build.VERSION.SDK_INT < 23) return;
        try {
            startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:" + getPackageName())));
        } catch (Exception e) {
            try {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            } catch (Exception e2) {
                Toast.makeText(this, "Open Settings > Battery to allow background use", Toast.LENGTH_LONG).show();
            }
        }
    }
}
