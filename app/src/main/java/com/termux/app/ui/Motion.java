package com.termux.app.ui;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.graphics.Matrix;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Bundle;
import android.view.Display;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.Interpolator;
import android.view.animation.OvershootInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.EditText;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.view.WindowCallbackWrapper;

import com.termux.R;
import com.termux.view.TerminalView;

import java.util.WeakHashMap;

/**
 * Crémux motion system.
 * <p>
 * One place decides how animations feel on this device:
 * <ul>
 *   <li><b>SMOOTH</b> (display can do 90Hz+): longer, softer curves whose durations are multiples of the 8.3ms
 *       frame, a small overshoot on release, and the highest refresh mode is requested for our windows.</li>
 *   <li><b>SNAPPY</b> (60Hz, usually low end): shorter durations, no overshoot, nothing that needs
 *       an extra offscreen pass. Motion starts on the very first frame of a touch.</li>
 * </ul>
 * Everything animates only transform/alpha (RenderThread properties), never layout, so the UI thread stays free.
 * <p>
 * Installed once from {@code TermuxApplication}; after that every activity gets window transitions and tap
 * feedback automatically. Add {@code view.setTag(R.id.cx_no_press, true)} to opt a view subtree out of tap feedback.
 */
public final class Motion {

    /** Ask the display for its fastest mode while our windows are on screen. */
    public static boolean REQUEST_HIGH_REFRESH = true;

    /** Material "emphasized decelerate": quick start, long soft landing. */
    public static final Interpolator ENTER = new PathInterpolator(0.05f, 0.7f, 0.1f, 1f);
    /** Material "emphasized accelerate": leaves quickly. */
    public static final Interpolator EXIT = new PathInterpolator(0.3f, 0f, 0.8f, 0.15f);
    /** Standard accelerate: a short, even exit (the emphasized one is too abrupt for a 90 ms fade). */
    public static final Interpolator LEAVE = new PathInterpolator(0.4f, 0f, 1f, 1f);
    private static final Interpolator PRESS = new PathInterpolator(0.2f, 0f, 0f, 1f);
    private static final Interpolator SPRING = new OvershootInterpolator(1.7f);

    private static boolean sSmooth;
    private static final WeakHashMap<Activity, PressCallback> sCallbacks = new WeakHashMap<>();

    private Motion() {}

    /** True when the display can run at 90Hz or more. */
    public static boolean isSmooth() {
        return sSmooth;
    }

    /** Picks a duration by tier: {@code smoothMs} on 90Hz+ displays, {@code snappyMs} on 60Hz. */
    public static long dur(long smoothMs, long snappyMs) {
        return sSmooth ? smoothMs : snappyMs;
    }

    /** Call once from {@code Application.onCreate}. */
    public static void install(@NonNull Application app) {
        sSmooth = detectSmooth(app);
        app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityCreated(@NonNull Activity a, @Nullable Bundle b) {
                a.getWindow().setWindowAnimations(windowStyle(a));
                if (!sCallbacks.containsKey(a)) {
                    PressCallback cb = new PressCallback(a.getWindow());
                    sCallbacks.put(a, cb);
                    a.getWindow().setCallback(cb);
                }
            }
            @Override public void onActivityResumed(@NonNull Activity a) {
                preferHighRefresh(a);
            }
            @Override public void onActivityPaused(@NonNull Activity a) {
                PressCallback cb = sCallbacks.get(a);
                if (cb != null) cb.release();
            }
            @Override public void onActivityDestroyed(@NonNull Activity a) {
                sCallbacks.remove(a);
            }
            @Override public void onActivityStarted(@NonNull Activity a) {}
            @Override public void onActivityStopped(@NonNull Activity a) {}
            @Override public void onActivitySaveInstanceState(@NonNull Activity a, @NonNull Bundle b) {}
        });
    }

    // ---------------------------------------------------------------- window transitions

    /**
     * The transition is chosen by the screen that is opening or closing:
     * <ul>
     *   <li><b>Slide</b> (default): drilling into a tool. The new screen slides in from the right and fades in over
     *       the old one, which drifts left a little. Going back reverses it.</li>
     *   <li><b>Rise</b>: chat, which behaves like a sheet. It lifts from the bottom edge and drops away.</li>
     *   <li><b>Fade</b>: settings, onboarding and the terminal. These are lateral switches, so the new screen just
     *       fades and settles in from 97%, with no sideways travel.</li>
     * </ul>
     * Every variant keeps the screen underneath fully opaque while it is covered, so the backdrop never shows through.
     */
    private static int windowStyle(@NonNull Activity a) {
        String n = a.getClass().getSimpleName();
        boolean smooth = sSmooth;
        if (n.equals("AiChatActivity")) return smooth ? R.style.CxWindowAnim_Rise_Smooth : R.style.CxWindowAnim_Rise_Snappy;
        if (n.equals("SettingsActivity") || n.equals("AiSettingsActivity") || n.equals("OnboardingActivity")
            || n.equals("TermuxActivity")) {
            return smooth ? R.style.CxWindowAnim_Fade_Smooth : R.style.CxWindowAnim_Fade_Snappy;
        }
        return smooth ? R.style.CxWindowAnim_Slide_Smooth : R.style.CxWindowAnim_Slide_Snappy;
    }

    // ---------------------------------------------------------------- refresh rate

    private static boolean detectSmooth(Context c) {
        try {
            DisplayManager dm = (DisplayManager) c.getSystemService(Context.DISPLAY_SERVICE);
            Display d = dm == null ? null : dm.getDisplay(Display.DEFAULT_DISPLAY);
            if (d == null) return false;
            float max = d.getRefreshRate();
            if (Build.VERSION.SDK_INT >= 23) {
                for (Display.Mode m : d.getSupportedModes()) max = Math.max(max, m.getRefreshRate());
            }
            return max >= 89f;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Pins the window to the display's fastest mode at the current resolution (no resolution switch, no flicker). */
    private static void preferHighRefresh(Activity a) {
        if (!REQUEST_HIGH_REFRESH || !sSmooth || Build.VERSION.SDK_INT < 23) return;
        try {
            Display d = a.getWindowManager().getDefaultDisplay();
            Display.Mode cur = d.getMode();
            Display.Mode best = cur;
            for (Display.Mode m : d.getSupportedModes()) {
                if (m.getPhysicalWidth() == cur.getPhysicalWidth() && m.getPhysicalHeight() == cur.getPhysicalHeight()
                    && m.getRefreshRate() > best.getRefreshRate() + 0.5f) best = m;
            }
            WindowManager.LayoutParams lp = a.getWindow().getAttributes();
            if (lp.preferredDisplayModeId != best.getModeId()) {
                lp.preferredDisplayModeId = best.getModeId();
                a.getWindow().setAttributes(lp);
            }
        } catch (Throwable ignored) {
            // Never let a display quirk break the screen.
        }
    }

    // ---------------------------------------------------------------- tap feedback

    /** Scales whatever clickable view sits under the finger, for every screen, without per-view wiring. */
    @SuppressLint("RestrictedApi")
    private static final class PressCallback extends WindowCallbackWrapper {
        private final Window mWindow;
        private final float mDensity;
        private final int mSlop;
        private View mPressed;
        private float mDownX, mDownY;

        PressCallback(Window w) {
            super(w.getCallback());
            mWindow = w;
            Context c = w.getContext();
            mDensity = c.getResources().getDisplayMetrics().density;
            mSlop = ViewConfiguration.get(c).getScaledTouchSlop();
        }

        @Override
        public boolean dispatchTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    release();
                    press(e);
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (mPressed != null && (Math.abs(e.getRawX() - mDownX) > mSlop || Math.abs(e.getRawY() - mDownY) > mSlop)) {
                        release(); // finger is scrolling or dragging away
                    }
                    break;
                case MotionEvent.ACTION_POINTER_DOWN:
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    release();
                    break;
                default:
                    break;
            }
            return super.dispatchTouchEvent(e);
        }

        private void press(MotionEvent e) {
            View root = mWindow.peekDecorView();
            if (root == null) return;
            View v = find(root, e.getX(), e.getY(), root.getWidth(), root.getHeight());
            if (v == null || v.getScaleX() != 1f || v.getScaleY() != 1f) return;
            float s = scaleFor(v);
            mPressed = v;
            mDownX = e.getRawX();
            mDownY = e.getRawY();
            v.animate().cancel();
            v.animate().scaleX(s).scaleY(s).setDuration(dur(110, 70)).setInterpolator(PRESS).start();
        }

        void release() {
            View v = mPressed;
            if (v == null) return;
            mPressed = null;
            v.animate().cancel();
            v.animate().scaleX(1f).scaleY(1f)
                .setDuration(dur(300, 150)).setInterpolator(sSmooth ? SPRING : PRESS).start();
        }

        /** Small things dip more, big cards barely move, so the effect reads the same at every size. */
        private float scaleFor(View v) {
            float dp = Math.max(v.getWidth(), v.getHeight()) / mDensity;
            if (dp <= 72) return 0.90f;
            if (dp <= 160) return 0.95f;
            if (dp <= 360) return 0.975f;
            return 0.988f;
        }

        /** Deepest enabled, clickable view at (x, y) in {@code v}'s own coordinates. */
        @Nullable
        private View find(View v, float x, float y, int rootW, int rootH) {
            if (v.getVisibility() != View.VISIBLE || v.getAlpha() == 0f) return null;
            if (x < 0 || y < 0 || x >= v.getWidth() || y >= v.getHeight()) return null;
            if (v.getTag(R.id.cx_no_press) != null) return null;
            if (v instanceof EditText || v instanceof TerminalView) return null;
            if (v instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) v;
                for (int i = g.getChildCount() - 1; i >= 0; i--) {
                    View c = g.getChildAt(i);
                    float cx = x + g.getScrollX() - c.getLeft();
                    float cy = y + g.getScrollY() - c.getTop();
                    Matrix m = c.getMatrix();
                    if (!m.isIdentity()) {
                        Matrix inv = new Matrix();
                        if (!m.invert(inv)) continue;
                        float[] p = {cx, cy};
                        inv.mapPoints(p);
                        cx = p[0];
                        cy = p[1];
                    }
                    View hit = find(c, cx, cy, rootW, rootH);
                    if (hit != null) return hit;
                }
            }
            if (v.isClickable() && v.isEnabled()) {
                // Full-screen scrims and click catchers must not shrink.
                if (v.getWidth() > rootW * 0.9f && v.getHeight() > rootH * 0.3f) return null;
                return v;
            }
            return null;
        }
    }
}
