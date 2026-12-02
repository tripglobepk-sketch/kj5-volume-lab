package dev.kj5.bridge;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * The whole app on one screen: the https address, the token, and Start/Stop.
 *
 * It starts the server and the tunnel, so no Termux, no PC and nothing to copy by hand
 * except the three lines the screen shows. Everything is built in code - the app ships
 * without a single resource file, like the volume pill next door.
 */
public class MainActivity extends Activity {

    /** The screen follows the tunnel while it is open, so the address shows up by itself. */
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            refresh();
            handler.postDelayed(this, 1000);
        }
    };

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
        subtitle.setText("One app for the whole bridge: an https address, a token, and a shell on "
                + "this phone through KernelSU's su. Cloudflared is downloaded once, run as "
                + "root and tunnelled to the local server, so the address it gives works from "
                + "a chat that only calls https - no Termux, no PC.");
        subtitle.setPadding(0, dp(8), 0, dp(14));
        root.addView(subtitle);

        status = new TextView(this);
        status.setPadding(0, 0, 0, dp(12));
        status.setTextIsSelectable(true);
        root.addView(status);

        root.addView(button("Start (server + https address)", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startService(new Intent(MainActivity.this, BridgeService.class));
                refresh();
            }
        }));

        root.addView(button("Stop", new View.OnClickListener() {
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

        root.addView(button("Restart (a new https address)", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                restart();
            }
        }));

        rootBox = new CheckBox(this);
        rootBox.setText("Run commands as root (su)");
        rootBox.setChecked(Prefs.root(this));
        rootBox.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                Prefs.setRoot(MainActivity.this, isChecked);
                restart();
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
        root.addView(output);

        TextView footer = new TextView(this);
        footer.setPadding(0, dp(18), 0, 0);
        footer.setText("In FreeMilk's Integrations tab: web API, the https base URL and its "
                + "/openapi.json from this screen, header X-Api-Key = the token. The quick "
                + "tunnel's address is new on every start, so add it again after Restart; the "
                + "LAN line is only for a browser on the same WiFi.\n\n"
                + "KernelSU asks for root the first time su is used - grant it to \"Phone "
                + "Bridge\". Without root the bridge still answers, but logcat, dumpsys and the "
                + "https address need it.");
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
        handler.removeCallbacks(tick);
        handler.postDelayed(tick, 1000);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(tick);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(tick);
        super.onDestroy();
    }

    private void restart() {
        stopService(new Intent(this, BridgeService.class));
        startService(new Intent(this, BridgeService.class));
        refresh();
    }

    private void refresh() {
        if (status == null) {
            return;
        }
        String http = "http://" + Net.ip(this) + ":" + Prefs.port(this);
        if (rootBox != null) {
            rootBox.setChecked(Prefs.root(this));
        }
        StringBuilder sb = new StringBuilder();
        if (Tunnel.up()) {
            sb.append("Base URL (https): ").append(Tunnel.url)
                    .append("\nOpenAPI document: ").append(Tunnel.url).append("/openapi.json");
        } else {
            sb.append("Base URL (https): none yet - ").append(Tunnel.state);
        }
        status.setText(sb
                .append("\nToken (X-Api-Key): ").append(Prefs.ensureToken(this))
                .append("\nBridge: ").append(BridgeService.state)
                .append("\nLAN (a browser only): ").append(http)
                .append("\nCommands: ")
                .append(Prefs.root(this) ? "su (root)" : "sh (no root, limited)")
                .append("\nThis phone: ").append(Build.MANUFACTURER).append(' ')
                .append(Build.MODEL).append(", Android ")
                .append(Build.VERSION.RELEASE));
    }

    private void copyBlock() {
        String base = Tunnel.up()
                ? Tunnel.url
                : "http://" + Net.ip(this) + ":" + Prefs.port(this);
        String block = "base URL  " + base + "\n"
                + "OpenAPI   " + base + "/openapi.json\n"
                + "X-Api-Key " + Prefs.ensureToken(this) + "\n";
        try {
            ClipboardManager clipboard =
                    (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (clipboard != null) {
                clipboard.setPrimaryClip(ClipData.newPlainText("Phone Bridge", block));
            }
            Toast.makeText(this, Tunnel.up()
                    ? "Copied the https details"
                    : "Copied the LAN details - the chat needs the https one",
                    Toast.LENGTH_LONG).show();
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
