package dev.yoba.ctsgesturebar;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.util.Log;
import android.widget.Toast;

/**
 * Launches the external Circle to Search app the user installed.
 * Shared by the module's own test button and the SystemUI hook.
 */
public final class CtsLauncher {

    public static final String TAG = "CtsGestureBar";
    public static final String CTS_PACKAGE = "com.google.android.cts";
    public static final String CTS_ACTIVITY = "com.google.android.cts.ui.activity.MainActivity";

    private static long sLastLaunchMs;

    private CtsLauncher() {
    }

    /**
     * @return true if an activity was started (or a launch just happened and
     *         this call was debounced), false if CTS could not be started.
     */
    public static synchronized boolean launch(Context context) {
        long now = System.currentTimeMillis();
        if (now - sLastLaunchMs < 1200) {
            return true; // long-click + touch timer can both fire; launch once
        }

        Intent intent = new Intent(Intent.ACTION_MAIN);
        intent.setComponent(new ComponentName(CTS_PACKAGE, CTS_ACTIVITY));
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_CLEAR_TOP
                | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        try {
            context.startActivity(intent);
            sLastLaunchMs = now;
            Log.i(TAG, "Launched " + CTS_PACKAGE + "/" + CTS_ACTIVITY);
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "Explicit CTS component failed, trying launcher intent", t);
        }

        try {
            Intent launch = context.getPackageManager().getLaunchIntentForPackage(CTS_PACKAGE);
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(launch);
                sLastLaunchMs = now;
                Log.i(TAG, "Launched CTS via launcher intent");
                return true;
            }
        } catch (Throwable t) {
            Log.w(TAG, "CTS launcher intent failed", t);
        }

        try {
            Toast.makeText(context, "CTS app not found: " + CTS_PACKAGE, Toast.LENGTH_LONG).show();
        } catch (Throwable ignored) {
            // Toast from SystemUI can fail in odd states; the log above is enough.
        }
        return false;
    }
}
