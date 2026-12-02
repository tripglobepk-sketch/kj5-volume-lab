package dev.kj5.glassvolume;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.ContentObserver;
import android.graphics.PixelFormat;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.WindowManager;

/**
 * Draws the liquid-glass volume pill over everything else.
 *
 * Three independent triggers, so the pill appears even if the ROM drops one of them:
 *
 *  1. the framework broadcast android.media.VOLUME_CHANGED_ACTION;
 *  2. a ContentObserver on the Settings.System keys AudioService writes (volume_music, ...);
 *  3. a level poll every few hundred milliseconds while the screen is on - this is the one that
 *     survives a ROM (or a SystemUI patch) that neither broadcasts nor writes the settings
 *     synchronously with a key press.
 *
 * The HiOS panel is kept out of the way by Settings.System "disable_volume_dialog" = 1, which
 * SystemUI's VolumeDialogControllerImpl reads and watches (see docs/glass-volume-ui.md).
 */
public class HudService extends Service {

    public static final String ACTION_PREVIEW = "dev.kj5.glassvolume.PREVIEW";
    public static final String ACTION_STOP = "dev.kj5.glassvolume.STOP";

    private static final String CHANNEL_ID = "hud";
    private static final int NOTIFICATION_ID = 71;

    private static final String ACTION_VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION";
    private static final String EXTRA_STREAM = "android.media.EXTRA_VOLUME_STREAM_TYPE";
    private static final String EXTRA_VALUE = "android.media.EXTRA_VOLUME_STREAM_VALUE";

    private static final String[] SETTING_KEYS = {
            "volume_music", "volume_ring", "volume_notification", "volume_alarm",
            "volume_voice", "volume_system", "volume_bluetooth_sco", "volume_accessibility"
    };

    /** AudioManager hides STREAM_BLUETOOTH_SCO, but the settings key is public. */
    private static final int STREAM_BLUETOOTH_SCO = 6;

    /** The streams the poller watches - the ones the volume keys can move. */
    private static final int[] POLL_STREAMS = {
            AudioManager.STREAM_MUSIC, AudioManager.STREAM_RING,
            AudioManager.STREAM_NOTIFICATION, AudioManager.STREAM_ALARM,
            AudioManager.STREAM_VOICE_CALL, AudioManager.STREAM_SYSTEM
    };

    private static final long POLL_MS = 200L;

    /** Shown on the app's screen, so a silent trigger can be diagnosed on the phone. */
    static volatile String lastTrigger = "nothing yet";

    /** Why the pill could not be put on the screen, shown on the app's screen too. */
    static volatile String lastError = "not attached yet";

    /** The switch SystemUI's VolumeDialogControllerImpl watches to hide the HiOS panel. */
    private static final String PANEL_KEY = "disable_volume_dialog";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final int[] polled = new int[POLL_STREAMS.length];

    private WindowManager windowManager;
    private AudioManager audio;
    private PowerManager powerManager;
    private GlassView hud;
    private WindowManager.LayoutParams params;
    private boolean attached;
    private boolean sideLeft;

    private int stream = AudioManager.STREAM_MUSIC;
    private int lastLevel = -1;
    private long suppressUntil;
    private int holdMs = 2200;
    private float opacity = 0.96f;
    private boolean haptics = true;
    private boolean warned;

    private final Runnable hideTask = new Runnable() {
        @Override
        public void run() {
            hideHud();
        }
    };

    private final Runnable pollTask = new Runnable() {
        @Override
        public void run() {
            try {
                pollOnce();
            } catch (Throwable ignored) {
            }
            handler.postDelayed(this, POLL_MS);
        }
    };

    private final BroadcastReceiver volumeReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null) {
                return;
            }
            int s = intent.getIntExtra(EXTRA_STREAM, AudioManager.STREAM_MUSIC);
            int v = intent.getIntExtra(EXTRA_VALUE, -1);
            if (v < 0) {
                v = safeVolume(s);
            }
            onVolumeChanged(s, v, "broadcast");
        }
    };

    private final ContentObserver settingsObserver = new ContentObserver(handler) {
        @Override
        public void onChange(boolean selfChange) {
            onChange(selfChange, null);
        }

        @Override
        public void onChange(boolean selfChange, Uri uri) {
            String key = uri == null ? null : uri.getLastPathSegment();
            int s = streamForKey(key);
            if (s < 0) {
                return;
            }
            onVolumeChanged(s, safeVolume(s), "settings");
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        audio = (AudioManager) getSystemService(AUDIO_SERVICE);
        powerManager = (PowerManager) getSystemService(POWER_SERVICE);
        for (int i = 0; i < polled.length; i++) {
            polled[i] = -1;
        }
        reload();

        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID, "Volume HUD", NotificationManager.IMPORTANCE_MIN);
        channel.setShowBadge(false);
        channel.setSound(null, null);
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.createNotificationChannel(channel);
        }

        IntentFilter filter = new IntentFilter(ACTION_VOLUME_CHANGED);
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(volumeReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(volumeReceiver, filter);
            }
        } catch (Throwable ignored) {
            // the ContentObserver and the poller below still drive the HUD
        }

        for (String key : SETTING_KEYS) {
            try {
                getContentResolver().registerContentObserver(
                        Settings.System.getUriFor(key), false, settingsObserver);
            } catch (Throwable ignored) {
                // ignore a single unwritable key
            }
        }

        rememberLevels();
        handler.postDelayed(pollTask, POLL_MS);

        // While this service runs the pill is the volume UI, so the HiOS panel is kept
        // out of the way - but only once the pill is actually allowed to draw.
        if (Settings.canDrawOverlays(this)) {
            ensurePanel(true);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        try {
            startForeground(NOTIFICATION_ID, buildNotification("Liquid-glass volume pill is running"));
        } catch (Throwable ignored) {
            // running without a foreground notification is still better than crashing
        }

        reload();
        String action = intent == null ? null : intent.getAction();

        if (ACTION_STOP.equals(action)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_PREVIEW.equals(action)) {
            detach();
            onVolumeChanged(stream, safeVolume(stream), "preview");
        }
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        try {
            unregisterReceiver(volumeReceiver);
        } catch (Throwable ignored) {
        }
        try {
            getContentResolver().unregisterContentObserver(settingsObserver);
        } catch (Throwable ignored) {
        }
        detach();
        // Never leave the phone without a volume UI: the service is going away, so the
        // HiOS panel comes back.
        ensurePanel(false);
        super.onDestroy();
    }

    // ---------------------------------------------------------------- volume plumbing

    private void reload() {
        holdMs = Math.max(900, Prefs.autoHideMs(this));
        opacity = Math.max(0.35f, Math.min(1f, Prefs.opacityPercent(this) / 100f));
        haptics = Prefs.haptics(this);
        sideLeft = Prefs.sideLeft(this);
    }

    private int safeVolume(int s) {
        try {
            return audio.getStreamVolume(s);
        } catch (Throwable t) {
            return -1;
        }
    }

    private void rememberLevels() {
        for (int i = 0; i < POLL_STREAMS.length; i++) {
            int level = safeVolume(POLL_STREAMS[i]);
            if (level >= 0) {
                polled[i] = level;
            }
        }
    }

    /**
     * Reads the levels straight from AudioManager. Nothing here depends on the ROM telling us
     * about a key press, which is what makes the pill show up every time.
     */
    private void pollOnce() {
        boolean interactive;
        try {
            interactive = powerManager == null || powerManager.isInteractive();
        } catch (Throwable t) {
            interactive = true;
        }
        if (!interactive) {
            return;
        }
        long now = System.currentTimeMillis();
        for (int i = 0; i < POLL_STREAMS.length; i++) {
            int level = safeVolume(POLL_STREAMS[i]);
            if (level < 0) {
                continue;
            }
            int previous = polled[i];
            polled[i] = level;
            if (previous < 0 || previous == level) {
                continue;
            }
            if (now < suppressUntil) {
                continue; // our own setStreamVolume() echo
            }
            onVolumeChanged(POLL_STREAMS[i], level, "poll");
            return;
        }
    }

    private int streamForKey(String key) {
        if (key == null) {
            return -1;
        }
        if ("volume_music".equals(key)) {
            return AudioManager.STREAM_MUSIC;
        }
        if ("volume_ring".equals(key)) {
            return AudioManager.STREAM_RING;
        }
        if ("volume_notification".equals(key)) {
            return AudioManager.STREAM_NOTIFICATION;
        }
        if ("volume_alarm".equals(key)) {
            return AudioManager.STREAM_ALARM;
        }
        if ("volume_voice".equals(key)) {
            return AudioManager.STREAM_VOICE_CALL;
        }
        if ("volume_system".equals(key)) {
            return AudioManager.STREAM_SYSTEM;
        }
        if ("volume_bluetooth_sco".equals(key)) {
            return STREAM_BLUETOOTH_SCO;
        }
        if ("volume_accessibility".equals(key)) {
            return AudioManager.STREAM_ACCESSIBILITY;
        }
        return -1;
    }

    private void onVolumeChanged(int s, int level, String source) {
        if (level < 0) {
            return;
        }
        if (System.currentTimeMillis() < suppressUntil) {
            return; // our own setStreamVolume() echo
        }
        stream = s;
        lastLevel = level;
        lastTrigger = source + ": stream " + s + " = " + level + "/"
                + Math.max(1, safeMax(s));
        showHud(level);
    }

    private int safeMax(int s) {
        try {
            return audio.getStreamMaxVolume(s);
        } catch (Throwable t) {
            return 15;
        }
    }

    // ---------------------------------------------------------------- the window

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private boolean attach() {
        if (attached && hud != null) {
            return true;
        }
        if (!Settings.canDrawOverlays(this)) {
            lastError = "no \"display over other apps\" permission";
            return false;
        }
        boolean blur = Build.VERSION.SDK_INT >= 31 && Prefs.blurBehind(this);
        if (addWindow(blur)) {
            return true;
        }
        if (blur) {
            // The frosted backdrop is cosmetic. A ROM that refuses window blur must not
            // cost the whole pill, so try once more without it.
            detach();
            if (addWindow(false)) {
                lastError = "blur refused by this ROM - pill drawn without it";
                return true;
            }
        }
        detach();
        return false;
    }

    /**
     * Adds the pill's window. Everything is inside one try/catch: the caller treats a
     * failure as "the pill is not on the screen" and can retry without blur.
     */
    private boolean addWindow(boolean blur) {
        try {
            hud = new GlassView(this);
            hud.setCallback(new GlassView.OnFractionChange() {
                @Override
                public void onFraction(float fraction) {
                    int max = Math.max(1, safeMax(stream));
                    int level = Math.round(fraction * max);
                    if (level != lastLevel) {
                        lastLevel = level;
                        suppressUntil = System.currentTimeMillis() + 500L;
                        try {
                            audio.setStreamVolume(stream, level, 0);
                        } catch (Throwable ignored) {
                        }
                        rememberLevels();
                        if (haptics && hud != null) {
                            hud.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                        }
                    }
                    hold();
                }
            });

            int pad = dp(7);
            params = new WindowManager.LayoutParams(
                    dp(Prefs.widthDp(this)) + pad * 2,
                    dp(Prefs.heightDp(this)) + pad * 2,
                    Build.VERSION.SDK_INT >= 26
                            ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                            : WindowManager.LayoutParams.TYPE_PHONE,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                    PixelFormat.TRANSLUCENT);
            params.gravity = (sideLeft ? Gravity.LEFT : Gravity.RIGHT) | Gravity.CENTER_VERTICAL;
            params.x = dp(Prefs.edgeDp(this));
            params.y = dp(Prefs.centerOffsetDp(this));

            if (blur) {
                params.setBlurBehindRadius(56);
                params.flags |= WindowManager.LayoutParams.FLAG_BLUR_BEHIND;
            }

            windowManager.addView(hud, params);
            hud.setVisibility(View.INVISIBLE);
            hud.setAlpha(0f);
            attached = true;
            lastError = "none";
            return true;
        } catch (Throwable t) {
            lastError = "window refused: " + t;
            hud = null;
            params = null;
            attached = false;
            return false;
        }
    }

    /**
     * Writes the switch SystemUI watches (see docs/glass-volume-ui.md), but only while it
     * can be written and only when it actually differs: a key press must not cost a
     * settings write every time, and a phone without WRITE_SETTINGS still works.
     */
    private void ensurePanel(boolean hidden) {
        try {
            if (!Settings.System.canWrite(this)) {
                return;
            }
            int value = Settings.System.getInt(getContentResolver(), PANEL_KEY, 0);
            if ((value != 0) == hidden) {
                return;
            }
            Settings.System.putInt(getContentResolver(), PANEL_KEY, hidden ? 1 : 0);
        } catch (Throwable ignored) {
        }
    }

    private void detach() {
        handler.removeCallbacks(hideTask);
        if (hud != null && attached) {
            try {
                windowManager.removeViewImmediate(hud);
            } catch (Throwable ignored) {
            }
        }
        hud = null;
        params = null;
        attached = false;
    }

    private void setTouchable(boolean touchable) {
        if (params == null || hud == null) {
            return;
        }
        if (touchable) {
            params.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        } else {
            params.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        }
        if (attached) {
            try {
                windowManager.updateViewLayout(hud, params);
            } catch (Throwable ignored) {
            }
        }
    }

    private void showHud(int level) {
        if (!attach()) {
            // No pill means no volume UI at all while the HiOS panel is hidden, so put
            // the panel back and say why on the notification.
            ensurePanel(false);
            askForOverlayPermission();
            return;
        }
        int max = Math.max(1, safeMax(stream));
        float fraction = Math.max(0f, Math.min(1f, level / (float) max));
        boolean wasVisible = hud.getVisibility() == View.VISIBLE;
        if (wasVisible) {
            hud.setFraction(fraction);
        } else {
            hud.setFractionImmediate(fraction);
        }

        setTouchable(true);
        hud.setVisibility(View.VISIBLE);
        hud.animate().cancel();
        if (!wasVisible) {
            hud.setAlpha(0f);
            hud.setScaleX(0.9f);
            hud.setScaleY(0.9f);
            hud.setTranslationX(dp(6) * (sideLeft ? -1f : 1f));
        }
        hud.animate()
                .alpha(opacity)
                .scaleX(1f)
                .scaleY(1f)
                .translationX(0f)
                .setDuration(190L)
                .start();
        hold();
    }

    private void hold() {
        handler.removeCallbacks(hideTask);
        handler.postDelayed(hideTask, holdMs);
    }

    private void hideHud() {
        if (hud == null) {
            return;
        }
        setTouchable(false);
        hud.animate().cancel();
        hud.animate()
                .alpha(0f)
                .scaleX(0.94f)
                .scaleY(0.94f)
                .translationX(dp(4) * (sideLeft ? -1f : 1f))
                .setDuration(150L)
                .withEndAction(new Runnable() {
                    @Override
                    public void run() {
                        if (hud != null) {
                            hud.setVisibility(View.INVISIBLE);
                        }
                    }
                })
                .start();
    }

    // ---------------------------------------------------------------- notification

    /**
     * The keys did reach us but the pill could not be put on the screen. Say so on the
     * notification instead of failing silently - the HiOS panel has just been restored,
     * so a key press still shows something.
     */
    private void askForOverlayPermission() {
        if (warned) {
            return;
        }
        warned = true;
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm == null) {
                return;
            }
            nm.notify(NOTIFICATION_ID,
                    buildNotification("Grant \"display over other apps\" to show the pill"));
        } catch (Throwable ignored) {
        }
    }

    private Notification buildNotification(String text) {
        Notification.Builder builder = new Notification.Builder(this, CHANNEL_ID);
        builder.setSmallIcon(android.R.drawable.ic_lock_silent_mode_off);
        builder.setContentTitle("Glass Volume");
        builder.setContentText(text);
        builder.setOngoing(true);
        builder.setShowWhen(false);
        builder.setContentIntent(PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        return builder.build();
    }
}
