package dev.kj5.glassvolume;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Setup screen. Everything is built in code - the app ships without a single resource file,
 * so there is no layout to inflate and nothing to break on a themed or modified ROM.
 */
public class MainActivity extends Activity {

    private interface ValueSink {
        void apply(int value);
    }

    /** The note in the repo: how the phone reaches whoever fixes the pill. */
    private static final String DOC_URL =
            "https://github.com/tripglobepk-sketch/kj5-volume-lab/blob/main/docs/phone-access.md";

    private float density;
    private TextView status;
    private Button side;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        density = getResources().getDisplayMetrics().density;
        askForNotificationPermission();

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("Glass Volume");
        title.setTextSize(24f);
        root.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("Vertical liquid-glass volume pill for the TECNO Spark 20 (KJ5). It takes "
                + "over from the HiOS volume panel while it is running.");
        subtitle.setPadding(0, dp(8), 0, dp(14));
        root.addView(subtitle);

        status = new TextView(this);
        status.setPadding(0, 0, 0, dp(12));
        root.addView(status);

        root.addView(button("Allow floating window", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    startActivity(new Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:" + getPackageName())));
                } catch (Throwable ignored) {
                }
            }
        }));

        side = button("Side: " + (Prefs.sideLeft(this) ? "left" : "right") + " - tap to switch",
                new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Prefs.setSideLeft(MainActivity.this, !Prefs.sideLeft(MainActivity.this));
                refresh();
                restartHud();
            }
        });
        root.addView(side);

        CheckBox haptics = new CheckBox(this);
        haptics.setText("Haptic tick on each step");
        haptics.setChecked(Prefs.haptics(this));
        haptics.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                Prefs.setHaptics(MainActivity.this, isChecked);
            }
        });
        root.addView(haptics);

        CheckBox blur = new CheckBox(this);
        blur.setText("Backdrop blur (Android 12+, if the ROM supports it)");
        blur.setChecked(Prefs.blurBehind(this));
        blur.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                Prefs.setBlurBehind(MainActivity.this, isChecked);
                restartHud();
            }
        });
        root.addView(blur);

        root.addView(slider("Width", 44, 84, Prefs.widthDp(this), " dp",
                new ValueSink() {
                    @Override
                    public void apply(int value) {
                        Prefs.setWidthDp(MainActivity.this, value);
                        restartHud();
                    }
                }));

        root.addView(slider("Height", 130, 300, Prefs.heightDp(this), " dp",
                new ValueSink() {
                    @Override
                    public void apply(int value) {
                        Prefs.setHeightDp(MainActivity.this, value);
                        restartHud();
                    }
                }));

        root.addView(slider("Distance from the edge", 0, 40, Prefs.edgeDp(this), " dp",
                new ValueSink() {
                    @Override
                    public void apply(int value) {
                        Prefs.setEdgeDp(MainActivity.this, value);
                        restartHud();
                    }
                }));

        root.addView(slider("Vertical offset", -200, 200, Prefs.centerOffsetDp(this), " dp",
                new ValueSink() {
                    @Override
                    public void apply(int value) {
                        Prefs.setCenterOffsetDp(MainActivity.this, value);
                        restartHud();
                    }
                }));

        root.addView(slider("Hide after", 1, 6, Math.max(1, Prefs.autoHideMs(this) / 1000), " s",
                new ValueSink() {
                    @Override
                    public void apply(int value) {
                        Prefs.setAutoHideMs(MainActivity.this, value * 1000);
                    }
                }));

        root.addView(slider("Opacity", 40, 100, Prefs.opacityPercent(this), " %",
                new ValueSink() {
                    @Override
                    public void apply(int value) {
                        Prefs.setOpacityPercent(MainActivity.this, value);
                        restartHud();
                    }
                }));

        root.addView(button("Copy the diagnosis report", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                copyReport();
            }
        }));

        root.addView(button("How to give the agent access to this phone",
                new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(DOC_URL)));
                } catch (Throwable ignored) {
                }
            }
        }));

        root.addView(button("Preview the pill", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startService(new Intent(MainActivity.this, HudService.class)
                        .setAction(HudService.ACTION_PREVIEW));
            }
        }));

        root.addView(button("Start", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setPanelHidden(true);
                startService(new Intent(MainActivity.this, HudService.class));
                refresh();
            }
        }));

        root.addView(button("Stop", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                stopService(new Intent(MainActivity.this, HudService.class));
                setPanelHidden(false);
                refresh();
            }
        }));

        TextView footer = new TextView(this);
        footer.setPadding(0, dp(18), 0, 0);
        footer.setText("The KernelSU module's Action button installs this app, grants the "
                + "floating-window permission, sets Settings.System disable_volume_dialog=1 "
                + "(that is what hides the HiOS panel) and starts the pill. All of it happens "
                + "live, so temporary root is enough - and the setting survives a reboot.");
        root.addView(footer);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        setContentView(scroll);
        refresh();

        if (Settings.canDrawOverlays(this)) {
            setPanelHidden(true);
            startService(new Intent(this, HudService.class));
        }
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
        boolean overlay = Settings.canDrawOverlays(this);
        boolean writable = Settings.System.canWrite(this);
        status.setText("Floating window: " + (overlay ? "granted" : "NOT granted")
                + "\nMay change system settings: " + (writable ? "yes" : "no")
                + "\nHiOS panel: "
                + (Settings.System.getInt(getContentResolver(), "disable_volume_dialog", 0) != 0
                ? "replaced" : "still default")
                + "\nLast volume trigger: " + HudService.lastTrigger
                + "\nPill window: " + HudService.lastError);
        if (side != null) {
            side.setText("Side: " + (Prefs.sideLeft(this) ? "left" : "right") + " - tap to switch");
        }
    }

    /**
     * Writes the switch SystemUI watches. Needs WRITE_SETTINGS, which the module's Action
     * grants with `appops set ... WRITE_SETTINGS allow`; without it the app still works,
     * it just cannot put the HiOS panel back on its own.
     */
    private void setPanelHidden(boolean hidden) {
        try {
            if (!Settings.System.canWrite(this)) {
                return;
            }
            Settings.System.putInt(getContentResolver(), "disable_volume_dialog", hidden ? 1 : 0);
        } catch (Throwable ignored) {
        }
    }

    /**
     * Everything that helps a pill that does not appear, in one block that can be pasted into
     * the chat: permissions, the panel switch, the last trigger, the window result and the
     * levels the poller watches. A plain app can read all of it, so this needs no root -
     * docs/phone-access.md says what else to run.
     */
    private String diagnostics() {
        StringBuilder sb = new StringBuilder("Glass Volume diagnostics\n");
        sb.append("android ").append(Build.VERSION.RELEASE)
                .append(" (sdk ").append(Build.VERSION.SDK_INT).append(")\n");
        sb.append("device ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                .append(", build ").append(Build.DISPLAY).append('\n');
        sb.append("screen ").append(getResources().getDisplayMetrics().widthPixels)
                .append('x').append(getResources().getDisplayMetrics().heightPixels)
                .append(" @").append(density).append('\n');
        sb.append("floating window ")
                .append(Settings.canDrawOverlays(this) ? "granted" : "NOT granted").append('\n');
        sb.append("change system settings ")
                .append(Settings.System.canWrite(this) ? "yes" : "no").append('\n');
        sb.append("disable_volume_dialog ").append(setting("disable_volume_dialog")).append('\n');
        sb.append("last trigger ").append(HudService.lastTrigger).append('\n');
        sb.append("pill window ").append(HudService.lastError).append('\n');

        AudioManager audio = (AudioManager) getSystemService(AUDIO_SERVICE);
        if (audio == null) {
            return sb.toString();
        }
        int[] streams = {
                AudioManager.STREAM_MUSIC, AudioManager.STREAM_RING,
                AudioManager.STREAM_NOTIFICATION, AudioManager.STREAM_ALARM,
                AudioManager.STREAM_VOICE_CALL, AudioManager.STREAM_SYSTEM
        };
        for (int stream : streams) {
            try {
                sb.append("stream ").append(stream).append(' ')
                        .append(audio.getStreamVolume(stream)).append('/')
                        .append(audio.getStreamMaxVolume(stream)).append('\n');
            } catch (Throwable ignored) {
                // a stream this build does not have
            }
        }
        return sb.toString();
    }

    private String setting(String key) {
        try {
            return String.valueOf(Settings.System.getInt(getContentResolver(), key, 0));
        } catch (Throwable t) {
            return "unreadable";
        }
    }

    private void copyReport() {
        try {
            ClipboardManager clipboard =
                    (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (clipboard != null) {
                clipboard.setPrimaryClip(
                        ClipData.newPlainText("Glass Volume", diagnostics()));
            }
            Toast.makeText(this, "Diagnosis copied - paste it into the chat",
                    Toast.LENGTH_LONG).show();
        } catch (Throwable ignored) {
        }
    }

    private void restartHud() {
        if (!Settings.canDrawOverlays(this)) {
            return;
        }
        Intent intent = new Intent(this, HudService.class);
        intent.setAction(HudService.ACTION_PREVIEW);
        startService(intent);
    }

    private void askForNotificationPermission() {
        if (Build.VERSION.SDK_INT < 33) {
            return;
        }
        try {
            if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 7);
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

    private LinearLayout slider(String label, int min, int max, int value, String unit,
                                final ValueSink sink) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, dp(12), 0, 0);

        final TextView head = new TextView(this);
        head.setText(label + ": " + value + unit);
        box.addView(head);

        SeekBar bar = new SeekBar(this);
        bar.setMax(Math.max(1, max - min));
        bar.setProgress(Math.max(0, Math.min(max - min, value - min)));
        final int floor = min;
        final String caption = label;
        final String suffix = unit;
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int v = floor + progress;
                head.setText(caption + ": " + v + suffix);
                if (fromUser) {
                    sink.apply(v);
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });
        box.addView(bar);
        return box;
    }
}
