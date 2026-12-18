package dev.yoba.ctsgesturebar.hook;

import android.app.ActivityManager;
import android.app.Application;
import android.graphics.Rect;
import android.hardware.input.InputManager;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.Display;
import android.view.InputChannel;
import android.view.InputEvent;
import android.view.InputEventReceiver;
import android.view.WindowManager;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

import android.content.ComponentName;
import android.content.pm.PackageManager;
import android.provider.Settings;

import java.lang.reflect.Method;

import dev.yoba.ctsgesturebar.CtsLauncher;
import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;

/**
 * LSPosed entry point (libxposed API 101, same as AnotherReYamf;
 * the legacy API 82 entry was never loaded by this framework, which
 * is why v1.x produced no log at all). Scope: SystemUI only.
 *
 * AOSP 13 has no long-press action on the gestural home handle
 * (com.android.systemui:id/home_handle): NavigationBar only wires a
 * long-click on the 3-button home button (onHomeLongClick -> Assist).
 * So this module:
 *   1. attaches its own long-press detection to every home_handle view
 *      in the navigation bar (gesture bar), and
 *   2. redirects NavigationBar.onHomeLongClick to CTS as well, which
 *      covers 3-button navigation and the variable-duration path.
 * Swipe-up-to-home is untouched: it is handled by the launcher through
 * an input monitor, and our touch listener cancels as soon as the
 * finger moves past touch slop.
 */
public class HookEntry extends XposedModule {

    private static final String TAG = CtsLauncher.TAG;
    private static final int TAG_ATTACHED = 0x43545347; // "CTSG"
    private static final long LONG_PRESS_MS = 450;

    @Override
    public void onPackageLoaded(PackageLoadedParam param) {
        log(Log.INFO, TAG, "onPackageLoaded: " + param.getPackageName());
        Log.i(TAG, "onPackageLoaded: " + param.getPackageName());
    }

    @Override
    public void onPackageReady(PackageReadyParam param) {
        if (!"com.android.systemui".equals(param.getPackageName())
                || !param.isFirstPackage()) {
            return;
        }
        log(Log.INFO, TAG, "Hooking SystemUI (libxposed API " + getApiVersion()
                + ", " + getFrameworkName() + " " + getFrameworkVersion() + ")");
        Log.i(TAG, "Hooking SystemUI");
        ClassLoader cl = param.getClassLoader();
        hookNavigationBar(cl);
        hookNavigationBarView(cl);
        hookNavBarDispatch(cl);
        hookApplicationAttach();
        scheduleAssistantRestore();
    }

    /** Hook every declared method with this name on the class. */
    private void hookByName(Class<?> clazz, String name, XposedInterface.Hooker hooker) {
        int count = 0;
        for (Method m : clazz.getDeclaredMethods()) {
            if (m.getName().equals(name)) {
                hook(m).intercept(hooker);
                count++;
            }
        }
        if (count == 0) {
            throw new NoSuchMethodError(clazz.getName() + "." + name);
        }
        Log.i(TAG, "Hooked " + clazz.getSimpleName() + "." + name + " x" + count);
    }

    private static Class<?> findClass(String name, ClassLoader cl) throws ClassNotFoundException {
        return Class.forName(name, false, cl);
    }

    private static Object getField(Object obj, String name) throws Exception {
        Field f = obj.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(obj);
    }

    private static Object callNoArg(Object obj, String name) throws Exception {
        Method m = obj.getClass().getMethod(name);
        m.setAccessible(true);
        return m.invoke(obj);
    }

    private void hookNavigationBar(ClassLoader cl) {
        final Class<?> navBar;
        try {
            navBar = findClass(
                    "com.android.systemui.navigationbar.NavigationBar", cl);
        } catch (Throwable t) {
            Log.w(TAG, "NavigationBar class not found, relying on view hook", t);
            return;
        }

        // 3-button home long-press (and variable-duration long-press):
        // launch CTS instead of Assist. If CTS fails to start, fall
        // through to the original Assist behaviour.
        try {
            hookByName(navBar, "onHomeLongClick", new XposedInterface.Hooker() {
                @Override
                public Object intercept(XposedInterface.Chain chain) throws Throwable {
                    Object arg = chain.getArgs().isEmpty() ? null : chain.getArg(0);
                    View v = arg instanceof View ? (View) arg : null;
                    if (v == null || isInLockTask(v.getContext())) {
                        return chain.proceed(); // keep original screen-pinning exit
                    }
                    if (CtsLauncher.launch(v.getContext())) {
                        return Boolean.TRUE;
                    }
                    return chain.proceed();
                }
            });
        } catch (Throwable t) {
            Log.w(TAG, "onHomeLongClick hook failed", t);
        }

        // prepareNavigationBarView() runs on init and every reorient;
        // (re)attach to the home handle after it.
        XposedInterface.Hooker attachAfter = new XposedInterface.Hooker() {
            @Override
            public Object intercept(XposedInterface.Chain chain) throws Throwable {
                Object result = chain.proceed();
                View navBarView = getNavBarView(chain.getThisObject());
                if (navBarView != null) {
                    attachToHomeHandles(navBarView);
                }
                return result;
            }
        };
        hookQuietly(navBar, "prepareNavigationBarView", attachAfter);
        hookQuietly(navBar, "reconfigureHomeLongClick", attachAfter);
    }

    private void hookNavigationBarView(ClassLoader cl) {
        final Class<?> navBarViewClass;
        try {
            navBarViewClass = findClass(
                    "com.android.systemui.navigationbar.NavigationBarView", cl);
        } catch (Throwable t) {
            Log.w(TAG, "NavigationBarView class not found", t);
            return;
        }
        XposedInterface.Hooker attachAfter = new XposedInterface.Hooker() {
            @Override
            public Object intercept(XposedInterface.Chain chain) throws Throwable {
                Object result = chain.proceed();
                if (chain.getThisObject() instanceof View) {
                    attachToHomeHandles((View) chain.getThisObject());
                }
                return result;
            }
        };
        hookQuietly(navBarViewClass, "onAttachedToWindow", attachAfter);
        hookQuietly(navBarViewClass, "onFinishInflate", attachAfter);
    }

    /**
     * Gesture-navigation path. In gestural mode the home_handle child
     * may never become the touch target (dead-zone delegation, launcher
     * input monitor), so also watch touches at the navigation bar root:
     * a still finger held in the centre of the bar for LONG_PRESS_MS
     * opens CTS. The original dispatch always runs unchanged, and
     * movement past touch slop cancels, so swipe-up home, quick-switch
     * and edge-back gestures are unaffected.
     */
    private void hookNavBarDispatch(ClassLoader cl) {
        String[] classes = {
                "com.android.systemui.navigationbar.NavigationBarView",
                "com.android.systemui.navigationbar.NavigationBarFrame",
        };
        for (String name : classes) {
            try {
                Class<?> clazz = findClass(name, cl);
                hookByName(clazz, "dispatchTouchEvent", new XposedInterface.Hooker() {
                    @Override
                    public Object intercept(XposedInterface.Chain chain) throws Throwable {
                        Object arg = chain.getArgs().isEmpty() ? null : chain.getArg(0);
                        if (chain.getThisObject() instanceof View
                                && arg instanceof MotionEvent) {
                            RootDetector.forView((View) chain.getThisObject())
                                    .onEvent((MotionEvent) arg);
                        }
                        return chain.proceed();
                    }
                });
                Log.i(TAG, "dispatchTouchEvent hooked: " + name);
            } catch (Throwable t) {
                Log.w(TAG, "dispatchTouchEvent hook failed: " + name, t);
            }
        }
    }

    private void hookQuietly(Class<?> clazz, String method, XposedInterface.Hooker hooker) {
        try {
            hookByName(clazz, method, hooker);
        } catch (Throwable t) {
            Log.w(TAG, "Hook failed: " + clazz.getSimpleName() + "." + method, t);
        }
    }

    private static View getNavBarView(Object navigationBar) {
        // Field name differs between AOSP versions: mView (13), mNavigationBarView (newer).
        for (String field : new String[]{"mView", "mNavigationBarView"}) {
            try {
                Object v = getField(navigationBar, field);
                if (v instanceof View) {
                    return (View) v;
                }
            } catch (Throwable ignored) {
            }
        }
        // Last resort: first View-typed field.
        try {
            for (Field f : navigationBar.getClass().getDeclaredFields()) {
                if (View.class.isAssignableFrom(f.getType())) {
                    f.setAccessible(true);
                    Object v = f.get(navigationBar);
                    if (v instanceof View) {
                        return (View) v;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static Context sContext;

    private static void attachToHomeHandles(View navBarView) {
        sContext = navBarView.getContext();
        try {
            int id = navBarView.getResources().getIdentifier(
                    "home_handle", "id", "com.android.systemui");
            if (id == 0) {
                Log.w(TAG, "home_handle id not found in SystemUI resources");
                return;
            }
            List<View> handles = new ArrayList<>();
            collectById(navBarView, id, handles);
            // Also via ButtonDispatcher, in case the inflated view is not
            // in the tree yet (horizontal + vertical layouts both exist).
            try {
                Object dispatcher = callNoArg(navBarView, "getHomeHandle");
                Object current = callNoArg(dispatcher, "getCurrentView");
                if (current instanceof View && !handles.contains(current)) {
                    handles.add((View) current);
                }
            } catch (Throwable ignored) {
            }
            for (View handle : handles) {
                attachLongPress(handle);
            }
            if (!handles.isEmpty()) {
                Log.i(TAG, "Attached long-press to " + handles.size() + " home_handle view(s)");
            }
        } catch (Throwable t) {
            Log.w(TAG, "attachToHomeHandles failed", t);
        }
    }

    private static void collectById(View root, int id, List<View> out) {
        if (root.getId() == id) {
            out.add(root);
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                collectById(group.getChildAt(i), id, out);
            }
        }
    }

    private static void attachLongPress(final View handle) {
        if (handle.getTag(TAG_ATTACHED) != null) {
            return;
        }
        handle.setTag(TAG_ATTACHED, Boolean.TRUE);
        handle.setClickable(true);
        handle.setLongClickable(true);
        handle.setHapticFeedbackEnabled(true);
        handle.setOnTouchListener(new LongPressTouchListener(handle));
        // Backup path if the view's own long-click timer wins the race;
        // CtsLauncher debounces, so CTS still opens exactly once.
        handle.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                return CtsLauncher.launch(v.getContext());
            }
        });
    }

    /**
     * Bottom-area mechanism (v3): the navigation bar window may never
     * receive the gesture-bar touch in gestural mode (the launcher's
     * input monitor owns that stream), so watch the raw gesture input
     * stream ourselves from inside SystemUI, the same way Quickstep
     * does. This is a monitor only: pointers are never pilfered, so
     * swipe-up home / quick-switch / back gestures are untouched.
     * A still finger held LONG_PRESS_MS in the bottom strip (centre
     * half, so corner-assistant and edge-back areas are excluded)
     * opens CTS directly.
     */
    private static Object sInputMonitor;
    private static InputEventReceiver sInputReceiver;
    private static boolean sMonitorStarted;

    private void hookApplicationAttach() {
        try {
            hookByName(Application.class, "attach", new XposedInterface.Hooker() {
                @Override
                public Object intercept(XposedInterface.Chain chain) throws Throwable {
                    Object result = chain.proceed();
                    Object arg = chain.getArgs().isEmpty() ? null : chain.getArg(0);
                    if (arg instanceof Context) {
                        sContext = (Context) arg;
                        Log.i(TAG, "SystemUI Application.attach, starting bottom-area monitor");
                        startBottomAreaMonitor((Context) arg);
                    }
                    return result;
                }
            });
        } catch (Throwable t) {
            Log.w(TAG, "Application.attach hook failed", t);
        }
    }

    private static synchronized void startBottomAreaMonitor(final Context context) {
        if (sMonitorStarted) {
            return;
        }
        try {
            InputManager im = (InputManager) context.getSystemService(Context.INPUT_SERVICE);
            Method monitor = InputManager.class.getDeclaredMethod(
                    "monitorGestureInput", String.class, int.class);
            monitor.setAccessible(true);
            sInputMonitor = monitor.invoke(im, "cts-gesture-bar", Display.DEFAULT_DISPLAY);
            Method getChannel = sInputMonitor.getClass().getDeclaredMethod("getInputChannel");
            getChannel.setAccessible(true);
            InputChannel channel = (InputChannel) getChannel.invoke(sInputMonitor);
            sInputReceiver = new BottomAreaReceiver(context, channel,
                    new Handler(Looper.getMainLooper()));
            sMonitorStarted = true;
            Log.i(TAG, "Bottom-area input monitor started");
        } catch (Throwable t) {
            Log.w(TAG, "Bottom-area input monitor failed", t);
        }
    }

    private static final class BottomAreaReceiver extends InputEventReceiver {
        private final Context mContext;
        private final Handler mHandler;
        private final int mSlop;
        private final float mBottomZonePx;
        private float mDownX;
        private float mDownY;
        private boolean mTracking;
        private boolean mFired;

        private final Runnable mFire = new Runnable() {
            @Override
            public void run() {
                if (mTracking && !mFired) {
                    mFired = true;
                    Log.i(TAG, "Bottom-area long-press detected, launching CTS");
                    try {
                        Vibrator vibrator = (Vibrator) mContext
                                .getSystemService(Context.VIBRATOR_SERVICE);
                        if (vibrator != null) {
                            vibrator.vibrate(VibrationEffect.createOneShot(
                                    50, VibrationEffect.DEFAULT_AMPLITUDE));
                        }
                    } catch (Throwable ignored) {
                    }
                    CtsLauncher.launch(mContext);
                }
            }
        };

        BottomAreaReceiver(Context context, InputChannel channel, Handler handler) {
            super(channel, handler.getLooper());
            mContext = context;
            mHandler = handler;
            mSlop = ViewConfiguration.get(context).getScaledTouchSlop();
            mBottomZonePx = 44 * context.getResources().getDisplayMetrics().density;
        }

        @Override
        public void onInputEvent(InputEvent event) {
            try {
                if (event instanceof MotionEvent) {
                    onMotion((MotionEvent) event);
                }
            } catch (Throwable t) {
                Log.w(TAG, "Bottom-area receiver error", t);
            } finally {
                finishInputEvent(event, true);
            }
        }

        private void onMotion(MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN: {
                    Rect bounds = displayBounds();
                    float x = event.getRawX();
                    float y = event.getRawY();
                    mTracking = bounds != null
                            && y >= bounds.height() - mBottomZonePx
                            && x >= bounds.width() * 0.25f
                            && x <= bounds.width() * 0.75f;
                    mFired = false;
                    mDownX = x;
                    mDownY = y;
                    mHandler.removeCallbacks(mFire);
                    if (mTracking) {
                        Log.i(TAG, "Bottom-area touch down x=" + (int) x + " y=" + (int) y
                                + " display=" + bounds.width() + "x" + bounds.height());
                        mHandler.postDelayed(mFire, LONG_PRESS_MS);
                    }
                    break;
                }
                case MotionEvent.ACTION_MOVE:
                    if (mTracking && (Math.abs(event.getRawX() - mDownX) > mSlop
                            || Math.abs(event.getRawY() - mDownY) > mSlop)) {
                        mTracking = false;
                        mHandler.removeCallbacks(mFire);
                    }
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    mTracking = false;
                    mHandler.removeCallbacks(mFire);
                    break;
                default:
                    break;
            }
        }

        private Rect displayBounds() {
            try {
                if (Build.VERSION.SDK_INT >= 30) {
                    WindowManager wm = (WindowManager) mContext
                            .getSystemService(Context.WINDOW_SERVICE);
                    if (wm != null) {
                        return wm.getCurrentWindowMetrics().getBounds();
                    }
                }
            } catch (Throwable ignored) {
            }
            android.util.DisplayMetrics dm = mContext.getResources().getDisplayMetrics();
            return new Rect(0, 0, dm.widthPixels, dm.heightPixels);
        }
    }

    /**
     * The default assistant resets away from Google on every restart on
     * this ROM, and CTS needs Google as assistant. Once SystemUI is up,
     * put the Google voice interaction service back if it was reset.
     * Runs inside SystemUI, which can write secure settings.
     */
    private void scheduleAssistantRestore() {
        final Handler handler = new Handler(Looper.getMainLooper());
        final int[] attempts = {0};
        final Runnable[] self = new Runnable[1];
        self[0] = new Runnable() {
            @Override
            public void run() {
                attempts[0]++;
                if (restoreGoogleAssistant() || attempts[0] >= 6) {
                    return;
                }
                handler.postDelayed(self[0], 5000);
            }
        };
        handler.postDelayed(self[0], 3000);
    }

    /** @return true when no further attempt is needed. */
    private boolean restoreGoogleAssistant() {
        Context context = sContext;
        if (context == null) {
            return false; // nav bar not attached yet, retry
        }
        final String google = "com.google.android.googlequicksearchbox"
                + "/com.google.android.voiceinteraction.GsaVoiceInteractionService";
        try {
            // Only restore if the Google assistant service actually exists.
            context.getPackageManager().getServiceInfo(
                    ComponentName.unflattenFromString(google),
                    PackageManager.MATCH_ALL);
        } catch (Throwable t) {
            Log.w(TAG, "Google assistant service not found, not restoring", t);
            return true;
        }
        try {
            String assistant = Settings.Secure.getString(
                    context.getContentResolver(), "assistant");
            String voice = Settings.Secure.getString(
                    context.getContentResolver(), "voice_interaction_service");
            if (google.equals(assistant) && google.equals(voice)) {
                Log.i(TAG, "Assistant already Google");
                return true;
            }
            Log.i(TAG, "Assistant was reset (assistant=" + assistant
                    + ", voice_interaction_service=" + voice + "), restoring Google");
            Settings.Secure.putString(context.getContentResolver(), "assistant", google);
            Settings.Secure.putString(
                    context.getContentResolver(), "voice_interaction_service", google);
            Log.i(TAG, "Assistant restored to Google");
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "Assistant restore failed", t);
            return true;
        }
    }

    private static boolean isInLockTask(Context context) {
        try {
            ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            return am != null && am.isInLockTaskMode();
        } catch (Throwable t) {
            return false;
        }
    }

    /** Long-press detector fed from the nav bar root's dispatchTouchEvent. */
    private static final class RootDetector {
        private static final int TAG_DETECTOR = 0x43545348; // "CTSH"

        private final View mView;
        private final Handler mHandler = new Handler(Looper.getMainLooper());
        private final int mSlop;
        private float mDownX;
        private float mDownY;
        private boolean mTracking;
        private boolean mFired;

        private final Runnable mFire = new Runnable() {
            @Override
            public void run() {
                if (mTracking && !mFired) {
                    mFired = true;
                    Log.i(TAG, "Gesture bar long-press detected");
                    mView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                    CtsLauncher.launch(mView.getContext());
                }
            }
        };

        private RootDetector(View view) {
            mView = view;
            mSlop = ViewConfiguration.get(view.getContext()).getScaledTouchSlop();
        }

        static RootDetector forView(View view) {
            Object existing = view.getTag(TAG_DETECTOR);
            if (existing instanceof RootDetector) {
                return (RootDetector) existing;
            }
            RootDetector detector = new RootDetector(view);
            view.setTag(TAG_DETECTOR, detector);
            return detector;
        }

        void onEvent(MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    mTracking = isInHandleRegion(event.getX(), event.getY());
                    mFired = false;
                    mDownX = event.getX();
                    mDownY = event.getY();
                    mHandler.removeCallbacks(mFire);
                    if (mTracking) {
                        Log.i(TAG, "Gesture bar touch down x=" + (int) event.getX()
                                + " y=" + (int) event.getY()
                                + " bar=" + mView.getWidth() + "x" + mView.getHeight());
                        mHandler.postDelayed(mFire, LONG_PRESS_MS);
                    }
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (mTracking && (Math.abs(event.getX() - mDownX) > mSlop
                            || Math.abs(event.getY() - mDownY) > mSlop)) {
                        mTracking = false;
                        mHandler.removeCallbacks(mFire);
                    }
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    mTracking = false;
                    mHandler.removeCallbacks(mFire);
                    break;
                default:
                    break;
            }
        }

        /** Centre half of the bar: the pill area, away from corner buttons. */
        private boolean isInHandleRegion(float x, float y) {
            int w = mView.getWidth();
            int h = mView.getHeight();
            if (w <= 0 || h <= 0) {
                return false;
            }
            if (w >= h) { // bottom bar
                return x >= w * 0.25f && x <= w * 0.75f;
            }
            return y >= h * 0.25f && y <= h * 0.75f; // side bar (landscape)
        }
    }

    /**
     * Own long-press timer so we do not depend on the handle view being
     * long-clickable in the ROM. Movement past touch slop cancels, so
     * swipe-up home / quick-switch gestures never trigger CTS.
     * Returns false: the view's normal touch handling still runs.
     */
    private static final class LongPressTouchListener implements View.OnTouchListener {
        private final View mView;
        private final Handler mHandler = new Handler(Looper.getMainLooper());
        private final int mSlop;
        private float mDownX;
        private float mDownY;
        private boolean mFired;

        private final Runnable mFire = new Runnable() {
            @Override
            public void run() {
                if (!mFired) {
                    mFired = true;
                    mView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                    CtsLauncher.launch(mView.getContext());
                }
            }
        };

        LongPressTouchListener(View view) {
            mView = view;
            mSlop = ViewConfiguration.get(view.getContext()).getScaledTouchSlop();
        }

        @Override
        public boolean onTouch(View v, MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    mFired = false;
                    mDownX = event.getX();
                    mDownY = event.getY();
                    mHandler.removeCallbacks(mFire);
                    mHandler.postDelayed(mFire, LONG_PRESS_MS);
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (Math.abs(event.getX() - mDownX) > mSlop
                            || Math.abs(event.getY() - mDownY) > mSlop) {
                        mHandler.removeCallbacks(mFire);
                    }
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    mHandler.removeCallbacks(mFire);
                    break;
                default:
                    break;
            }
            return false;
        }
    }
}
