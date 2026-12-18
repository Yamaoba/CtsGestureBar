package dev.yoba.ctsgesturebar.hook;

import android.app.ActivityManager;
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
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import dev.yoba.ctsgesturebar.CtsLauncher;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * LSPosed entry point (legacy Xposed API 82). Scope: SystemUI only.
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
public class HookEntry implements IXposedHookLoadPackage {

    private static final String TAG = CtsLauncher.TAG;
    private static final int TAG_ATTACHED = 0x43545347; // "CTSG"
    private static final long LONG_PRESS_MS = 450;

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam param) {
        if (!"com.android.systemui".equals(param.packageName)) {
            return;
        }
        Log.i(TAG, "Hooking SystemUI, process=" + param.processName);
        ClassLoader cl = param.classLoader;
        hookNavigationBar(cl);
        hookNavigationBarView(cl);
        hookNavBarDispatch(cl);
    }

    /** Hook every declared method with this name on the class. */
    private void hookByName(Class<?> clazz, String name, XC_MethodHook callback) {
        int count = 0;
        for (Method m : clazz.getDeclaredMethods()) {
            if (m.getName().equals(name)) {
                XposedBridge.hookMethod(m, callback);
                count++;
            }
        }
        if (count == 0) {
            throw new NoSuchMethodError(clazz.getName() + "." + name);
        }
        Log.i(TAG, "Hooked " + clazz.getSimpleName() + "." + name + " x" + count);
    }

    private static Class<?> findClass(String name, ClassLoader cl)
            throws ClassNotFoundException {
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
            hookByName(navBar, "onHomeLongClick", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    Object arg = param.args.length == 0 ? null : param.args[0];
                    View v = arg instanceof View ? (View) arg : null;
                    if (v == null || isInLockTask(v.getContext())) {
                        return; // keep original screen-pinning exit
                    }
                    if (CtsLauncher.launch(v.getContext())) {
                        param.setResult(Boolean.TRUE);
                    }
                }
            });
        } catch (Throwable t) {
            Log.w(TAG, "onHomeLongClick hook failed", t);
        }

        // prepareNavigationBarView() runs on init and every reorient;
        // (re)attach to the home handle after it.
        XC_MethodHook attachAfter = new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                View navBarView = getNavBarView(param.thisObject);
                if (navBarView != null) {
                    attachToHomeHandles(navBarView);
                }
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
        XC_MethodHook attachAfter = new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                if (param.thisObject instanceof View) {
                    attachToHomeHandles((View) param.thisObject);
                }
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
                hookByName(clazz, "dispatchTouchEvent", new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        Object arg = param.args.length == 0 ? null : param.args[0];
                        if (param.thisObject instanceof View
                                && arg instanceof MotionEvent) {
                            RootDetector.forView((View) param.thisObject)
                                    .onEvent((MotionEvent) arg);
                        }
                    }
                });
                Log.i(TAG, "dispatchTouchEvent hooked: " + name);
            } catch (Throwable t) {
                Log.w(TAG, "dispatchTouchEvent hook failed: " + name, t);
            }
        }
    }

    private void hookQuietly(Class<?> clazz, String method, XC_MethodHook callback) {
        try {
            hookByName(clazz, method, callback);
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

    private static void attachToHomeHandles(View navBarView) {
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
