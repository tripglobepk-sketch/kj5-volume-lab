package dev.kj5.bridge;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * The setup screen: the address on this WiFi, the port, the token and Start/Stop.
 *
 * Everything is built in code - the app ships without a single resource file, like the
 * volume pill next door, so nothing can fail to inflate on a themed ROM.
 */
public class MainActivity extends Activity {

    private float density;
    private TextView status;
    private TextView output;
    private CheckBox rootBox;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        density = getResources().getDisplayMetrics().density;
        Prefs.ensureToken(this);
        askForNotificationPermission();

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("Phone Bridge");
        title.setTextSize(24f);
        root.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("A token-protected HTTP bridge on this WiFi. It runs one shell command "
                + "per request through KernelSU's su, so the agent that fixes the volume pill "
                + "can read logcat and dumpsys - and change the phone - without a cable.");
        subtitle.setPadding(0, dp(8), 0, dp(14));
        root.addView(subtitle);

        status = new TextView(this);
        status.setPadding(0, 0, 0, dp(12));
        status.setTextIsSelectable(true);
        root.addView(status);

        root.addView(button("Start the bridge", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startService(new Intent(MainActivity.this, BridgeService.class));
                refresh();
            }
        }));

        root.addView(button("Stop the bridge", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                stopService(new Intent(MainActivity.this, BridgeService.class));
                refresh();
            }
        }));

        root.addView(button("Copy the connection details", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                copyBlock();
            }
        }));

        root.addView(button("New token (restart the bridge)", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Prefs.setToken(MainActivity.this, Prefs.newToken());
                stopService(new Intent(MainActivity.this, BridgeService.class));
                startService(new Intent(MainActivity.this, BridgeService.class));
                copyBlock();
            }
        }));

        rootBox = new CheckBox(this);
        rootBox.setText("Run commands as root (su)");
        rootBox.setChecked(Prefs.root(this));
        rootBox.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                Prefs.setRoot(MainActivity.this, isChecked);
                stopService(new Intent(MainActivity.this, BridgeService.class));
                startService(new Intent(MainActivity.this, BridgeService.class));
                refresh();
            }
        });
        root.addView(rootBox);

        root.addView(button("Test the bridge here", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                test();
            }
        }));

        output = new TextView(this);
        output.setPadding(0, dp(12), 0, 0);
        output.setTextIsSelectable(true);
        if (Build.VERSION.SDK_INT >= 12) {
            output.setTextSize(12f);
        }
        root.addView(output);

        TextView footer = new TextView(this);
        footer.setPadding(0, dp(18), 0, 0);
        footer.setText("Add it in FreeMilk's Integrations tab: web API, the base URL and the "
                + "OpenAPI document from this screen, header X-Api-Key = the token. It only "
                + "works on the WiFi this phone is on - and the token is the only lock, so "
                + "press \"New token\" when you are done and stop the bridge afterwards.\n\n"
                + "KernelSU asks for root the first time su is used; grant it to \"Phone "
                + "Bridge\" and the checkbox above does the rest.");
        root.addView(footer);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        setContentView(scroll);

        startService(new Intent(this, BridgeService.class));
        refresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        if (status == null) {
            return;
        }
        String ip = Net.ip(this);
        int port = Prefs.port(this);
        String token = Prefs.ensureToken(this);
        if (rootBox != null) {
            rootBox.setChecked(Prefs.root(this));
        }
        status.setText("Base URL: http://" + ip + ":" + port
                + "\nOpenAPI document: http://" + ip + ":" + port + "/openapi.json"
                + "\nToken (X-Api-Key): " + token
                + "\nBridge: " + BridgeService.state
                + "\nCommands: " + (Prefs.root(this) ? "su (root)" : "sh (no root, limited)")
                + "\nThis phone: " + Build.MANUFACTURER + " " + Build.MODEL
                + ", Android " + Build.VERSION.RELEASE);
    }

    private void copyBlock() {
        String ip = Net.ip(this);
        int port = Prefs.port(this);
        String block = "base URL  http://" + ip + ":" + port + "\n"
                + "OpenAPI   http://" + ip + ":" + port + "/openapi.json\n"
                + "X-Api-Key " + Prefs.ensureToken(this) + "\n";
        try {
            ClipboardManager clipboard =
                    (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (clipboard != null) {
                clipboard.setPrimaryClip(
                        ClipData.newPlainText("Phone Bridge", block));
            }
            Toast.makeText(this, "Connection details copied", Toast.LENGTH_SHORT).show();
        } catch (Throwable ignored) {
        }
    }

    /** Proves that su works and that a command's output comes back at all. */
    private void test() {
        final boolean root = Prefs.root(this);
        if (output != null) {
            output.setText("running: id" + (root ? " as root" : "") + " ...");
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                final Shell.Result result = Shell.run(
                        "id; getprop ro.product.model; getprop ro.build.version.release", root);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (output == null) {
                            return;
                        }
                        output.setText("code " + result.code + "\n" + result.out
                                + (result.err.isEmpty() ? "" : "\nerr " + result.err));
                    }
                });
            }
        }, "bridge-test").start();
    }

    private void askForNotificationPermission() {
        if (Build.VERSION.SDK_INT < 33) {
            return;
        }
        try {
            if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(
                        new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 7);
            }
        } catch (Throwable ignored) {
        }
    }

    private int dp(int value) {
        return Math.round(value * density);
    }

    private Button button(String text, View.OnClickListener listener) {
        Button b = new Button(this);
        b.setText(text);
        b.setOnClickListener(listener);
        b.setAllCaps(false);
        return b;
    }
}
