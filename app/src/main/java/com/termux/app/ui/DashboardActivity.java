package com.termux.app.ui;

import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Bundle;
import android.app.AlertDialog;
import android.os.IBinder;
import android.os.SystemClock;
import android.view.HapticFeedbackConstants;
import android.view.animation.OvershootInterpolator;
import android.text.format.DateUtils;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.NonNull;

import com.termux.R;
import com.termux.app.TermuxService;
import com.termux.app.activities.SettingsActivity;
import com.termux.shared.termux.TermuxConstants;
import com.termux.shared.termux.shell.command.runner.terminal.TermuxSession;
import com.termux.terminal.TerminalSession;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** The Home screen: environment status, quick actions and recent sessions. */
public class DashboardActivity extends RedesignActivity {

    private TermuxService mService;
    private boolean mBound = false;

    private final ServiceConnection mConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            mService = ((TermuxService.LocalBinder) binder).service;
            refresh();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            mService = null;
            refresh();
        }
    };

    // ---------- Easter egg: tap the logo 3 times within a second ----------

    private final long[] mLogoTaps = new long[3];
    private int mLogoTapCount = 0;

    private void setupEasterEgg() {
        final View logo = findViewById(R.id.brand_logo);
        if (logo == null) return;
        logo.setOnClickListener(v -> {
            long now = SystemClock.elapsedRealtime();
            // Keep the last three tap times; three taps inside 1000 ms trigger the egg.
            mLogoTaps[mLogoTapCount % 3] = now;
            mLogoTapCount++;
            if (mLogoTapCount < 3) return;
            long oldest = mLogoTaps[mLogoTapCount % 3];
            if (now - oldest <= 1000) {
                mLogoTapCount = 0;
                java.util.Arrays.fill(mLogoTaps, 0);
                playEasterEgg(logo);
            }
        });
    }

    private void playEasterEgg(View logo) {
        logo.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        logo.animate().rotationBy(720f).scaleX(1.25f).scaleY(1.25f).setDuration(650)
            .setInterpolator(new OvershootInterpolator(1.2f))
            .withEndAction(() -> logo.animate().scaleX(1f).scaleY(1f).setDuration(200).start())
            .start();
        String version = "";
        try { version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception ignored) { }
        String msg = "$ whoami\nreverse engineer\n\n"
            + "$ ./reaper --decompile everything\n[ok] 0 secrets left unread\n\n"
            + "$ sudo make me a sandwich\n[ok] 1 eclair + 1 cake\n\n"
            + "Crémux " + version + "\nbuilt on a phone, for phones.";
        UiPrefs.show(this, new AlertDialog.Builder(this)
            .setTitle("You found it 🥐")
            .setMessage(msg)
            .setPositiveButton("Nice", null));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // Fresh start: show the 3-card walkthrough first. It returns here when finished or skipped.
        if (!OnboardingActivity.isDone(this)) {
            startActivity(new Intent(this, OnboardingActivity.class));
            finish();
            return;
        }
        setContentView(R.layout.activity_dashboard);

        setupEasterEgg();

        findViewById(R.id.btn_search).setOnClickListener(v ->
            startActivity(new Intent(this, PackageManagerActivity.class).putExtra("focus_search", true)));
        findViewById(R.id.btn_settings).setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));
        findViewById(R.id.status_card).setOnClickListener(v -> TerminalCommands.openTerminal(this));

        findViewById(R.id.qa_templates).setOnClickListener(v -> startActivity(new Intent(this, CommandTemplatesActivity.class)));
        findViewById(R.id.qa_install).setOnClickListener(v -> startActivity(new Intent(this, PackageManagerActivity.class)));
        findViewById(R.id.qa_storage).setOnClickListener(v -> TerminalCommands.run(this, "termux-setup-storage"));
        findViewById(R.id.qa_sessions).setOnClickListener(v -> startActivity(new Intent(this, SessionsActivity.class)));
        findViewById(R.id.quick_see_all).setOnClickListener(v -> startActivity(new Intent(this, CommandTemplatesActivity.class)));

        findViewById(R.id.sync_card).setOnClickListener(v -> startActivity(new Intent(this, GitHubSyncActivity.class)));
        findViewById(R.id.decompile_card).setOnClickListener(v -> startActivity(new Intent(this, com.termux.app.ai.DecompileActivity.class)));
        findViewById(R.id.rebuild_card).setOnClickListener(v -> startActivity(new Intent(this,
            com.termux.app.ai.RebuildActivity.class)));
        findViewById(R.id.ai_card).setOnClickListener(v -> startActivity(new Intent(this,
            com.termux.app.ai.AiConfig.isConfigured(this) ? com.termux.app.ai.AiChatActivity.class
                : com.termux.app.ai.AiSettingsActivity.class)));

        findViewById(R.id.nav_terminal).setOnClickListener(v -> TerminalCommands.openTerminal(this));
        findViewById(R.id.nav_sync).setOnClickListener(v -> startActivity(new Intent(this, GitHubSyncActivity.class)));
        findViewById(R.id.nav_files).setOnClickListener(v -> startActivity(new Intent(this, FileManagerActivity.class)));
        findViewById(R.id.nav_settings).setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));
    }

    @Override
    protected void onStart() {
        super.onStart();
        // Bind only if the service is already running; Home never starts it by itself.
        try {
            mBound = bindService(new Intent(this, TermuxService.class), mConnection, 0);
        } catch (Exception e) {
            mBound = false;
        }
        refresh();
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (mBound) {
            try {
                unbindService(mConnection);
            } catch (Exception ignored) { }
            mBound = false;
        }
        mService = null;
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    @NonNull
    private List<TerminalSession> sessions() {
        List<TerminalSession> out = new ArrayList<>();
        if (mService == null) return out;
        for (TermuxSession ts : new ArrayList<>(mService.getTermuxSessions())) {
            if (ts.getTerminalSession() != null) out.add(ts.getTerminalSession());
        }
        Collections.sort(out, (a, b) -> Long.compare(RecentSessions.lastActive(b), RecentSessions.lastActive(a)));
        return out;
    }

    private void refresh() {
        refreshSync();
        refreshAi();
        boolean installed = new File(TermuxConstants.TERMUX_PREFIX_DIR_PATH + "/bin/login").exists();
        List<TerminalSession> sessions = sessions();

        TextView title = findViewById(R.id.status_title);
        TextView subtitle = findViewById(R.id.status_subtitle);
        View dot = findViewById(R.id.status_dot);
        if (!installed) {
            title.setText("Setup required");
            subtitle.setText("Tap to install the environment");
            dot.setBackgroundResource(R.drawable.dot_orange);
        } else {
            title.setText("Ready");
            subtitle.setText(sessions.isEmpty() ? "Tap to open a terminal" : "Active");
            dot.setBackgroundResource(R.drawable.dot_green);
        }
    }

    private void refreshAi() {
        ((TextView) findViewById(R.id.ai_subtitle)).setText(com.termux.app.ai.AiConfig.summary(this));
    }

    private void refreshSync() {
        TextView sub = findViewById(R.id.sync_subtitle);
        if (!GitHubCredentials.hasCredentials(this)) {
            sub.setText("Not connected");
            return;
        }
        String repo = GitHubCredentials.getLastRepo(this);
        long t = GitHubCredentials.getLastTime(this);
        if (repo == null || t == 0) {
            sub.setText("Signed in as " + GitHubCredentials.getUser(this) + "");
        } else {
            String run = GitHubCredentials.getLastRun(this);
            sub.setText("" + DateUtils.getRelativeTimeSpanString(t,
                System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE)
                + (run != null ? " · " + run.toLowerCase(java.util.Locale.US) : ""));
        }
    }
}
