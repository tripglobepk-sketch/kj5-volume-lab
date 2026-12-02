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
import android.provider.Settings;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.WindowManager;

/**
 * Draws the liquid-glass volume pill over everything else.
 *
 * It follows the framework broadcast android.media.VOLUME_CHANGED_ACTION, plus a
 * ContentObserver on Settings.System as a fallback (the keys AudioService writes per stream),
 * so it reacts to the hardware keys, the notification shade, apps and its own slider.
 *
 * The HiOS panel is kept out of the way by Settings.System "disable_volume_dialog" = 1,
 * which SystemUI's VolumeDialogControllerImpl reads and watches (see docs/glass-volume-ui.md).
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

    private final Handler handler = new Handler(Looper.getMainLooper());

    private WindowManager windowManager;
    private AudioManager audio;
    private GlassView hud;
    private WindowManager.LayoutParams params;
    private boolean attached;

    private int stream = AudioManager.STREAM_MUSIC;
    private int lastLevel = -1;
    private long suppressUntil;
    private int holdMs = 2200;
    private float opacity = 0.92f;
    private boolean haptics = true;

    private final Runnable hideTask = new Runnable() {
        @Override
        public void run() {
            hideHud();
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
            onVolumeChanged(s, v);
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
            onVolumeChanged(s, safeVolume(s));
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        audio = (AudioManager) getSystemService(AUDIO_SERVICE);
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
            // the ContentObserver below still drives the HUD
        }

        for (String key : SETTING_KEYS) {
            try {
                getContentResolver().registerContentObserver(
                        Settings.System.getUriFor(key), false, settingsObserver);
            } catch (Throwable ignored) {
                // ignore a single unwritable key
            }
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        try {
            startForeground(NOTIFICATION_ID, buildNotification());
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
            onVolumeChanged(stream, safeVolume(stream));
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
        super.onDestroy();
    }

    // ---------------------------------------------------------------- volume plumbing

    private void reload() {
        holdMs = Math.max(900, Prefs.autoHideMs(this));
        opacity = Math.max(0.35f, Math.min(1f, Prefs.opacityPercent(this) / 100f));
        haptics = Prefs.haptics(this);
    }

    private int safeVolume(int s) {
        try {
            return audio.getStreamVolume(s);
        } catch (Throwable t) {
            return -1;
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

    private void onVolumeChanged(int s, int level) {
        if (level < 0) {
            return;
        }
        if (System.currentTimeMillis() < suppressUntil) {
            return; // our own setStreamVolume() echo
        }
        stream = s;
        lastLevel = level;
        showHud(level);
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
            return false;
        }
        try {
            hud = new GlassView(this);
            hud.setCallback(new GlassView.OnFractionChange() {
                @Override
                public void onFraction(float fraction) {
                    int max = Math.max(1, audio.getStreamMaxVolume(stream));
                    int level = Math.round(fraction * max);
                    if (level != lastLevel) {
                        lastLevel = level;
                        suppressUntil = System.currentTimeMillis() + 450L;
                        try {
                            audio.setStreamVolume(stream, level, 0);
                        } catch (Throwable ignored) {
                        }
                        if (haptics && hud != null) {
                            hud.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                        }
                    }
                    hold();
                }
            });

            params = new WindowManager.LayoutParams(
                    dp(Prefs.widthDp(this)),
                    dp(62),
                    Build.VERSION.SDK_INT >= 26
                            ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                            : WindowManager.LayoutParams.TYPE_PHONE,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                    PixelFormat.TRANSLUCENT);
            params.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            params.y = dp(Prefs.bottomDp(this));

            if (Build.VERSION.SDK_INT >= 31 && Prefs.blurBehind(this)) {
                try {
                    params.setBlurBehindRadius(48);
                    params.flags |= WindowManager.LayoutParams.FLAG_BLUR_BEHIND;
                } catch (Throwable ignored) {
                    // no blur on this device: the translucent slab still reads as glass
                }
            }

            windowManager.addView(hud, params);
            hud.setVisibility(View.INVISIBLE);
            hud.setAlpha(0f);
            attached = true;
            return true;
        } catch (Throwable t) {
            hud = null;
            params = null;
            attached = false;
            return false;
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
            return;
        }
        int max = Math.max(1, audio.getStreamMaxVolume(stream));
        boolean wasVisible = hud.getVisibility() == View.VISIBLE;
        if (wasVisible) {
            hud.setFraction(level / (float) max);
        } else {
            hud.setFractionImmediate(level / (float) max);
        }

        setTouchable(true);
        hud.setVisibility(View.VISIBLE);
        hud.animate().cancel();
        if (!wasVisible) {
            hud.setAlpha(0f);
            hud.setScaleX(0.92f);
            hud.setScaleY(0.92f);
        }
        hud.animate()
                .alpha(opacity)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(180L)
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
                .scaleX(0.96f)
                .scaleY(0.96f)
                .setDuration(160L)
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

    private Notification buildNotification() {
        Notification.Builder builder = new Notification.Builder(this, CHANNEL_ID);
        builder.setSmallIcon(android.R.drawable.ic_lock_silent_mode_off);
        builder.setContentTitle("Glass Volume");
        builder.setContentText("Liquid-glass volume HUD is running");
        builder.setOngoing(true);
        builder.setShowWhen(false);
        builder.setContentIntent(PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        return builder.build();
    }
}
