package dev.yoba.ctsgesturebar;

import android.app.Activity;
import android.content.ComponentName;
import android.content.pm.ActivityInfo;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/** Module settings / test screen. No UI resources, built in code. */
public class MainActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);

        TextView info = new TextView(this);
        info.setText("CTS Gesture Bar\n\n"
                + "Long-press the bottom area of the screen (gesture bar) to open:\n"
                + CtsLauncher.CTS_PACKAGE + "\n"
                + CtsLauncher.CTS_ACTIVITY + "\n\n"
                + "Setup:\n"
                + "1. Enable this module in LSPosed.\n"
                + "2. Scope: SystemUI (com.android.systemui) only.\n"
                + "3. Reboot, or restart SystemUI.\n"
                + "4. Long-press the gesture bar.\n\n"
                + "Assistant auto-restore: if the default assistant resets "
                + "away from Google after a restart, the module puts Google "
                + "back a few seconds after SystemUI starts.\n"
                + "Current assistant: "
                + android.provider.Settings.Secure.getString(
                        getContentResolver(), "assistant") + "\n\n"
                + ctsStatus());
        root.addView(info);

        Button test = new Button(this);
        test.setText("Test: launch CTS now");
        test.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!CtsLauncher.launch(MainActivity.this)) {
                    Toast.makeText(MainActivity.this,
                            "Could not launch CTS", Toast.LENGTH_LONG).show();
                }
            }
        });
        root.addView(test);

        setContentView(root);
    }

    private String ctsStatus() {
        try {
            ActivityInfo ai = getPackageManager().getActivityInfo(
                    new ComponentName(CtsLauncher.CTS_PACKAGE, CtsLauncher.CTS_ACTIVITY), 0);
            return "CTS activity found. Exported: " + ai.exported
                    + (ai.exported ? "" : " (SystemUI can still start it; this test button may fail)");
        } catch (Throwable t) {
            return "CTS activity NOT found. Is " + CtsLauncher.CTS_PACKAGE + " installed?";
        }
    }
}
