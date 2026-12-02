package dev.kj5.bridge;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;

/**
 * Keeps the bridge alive in the background and owns the server and the tunnel.
 *
 * A foreground service is what stops the ROM from freezing the app while nothing is on the
 * screen - a bridge that only listens while the app is open is useless, and the tunnel has
 * to keep running for the https address to stay alive.
 */
public class BridgeService extends Service {

    public static final String ACTION_STOP = "dev.kj5.bridge.STOP";

    private static final String CHANNEL_ID = "bridge";
    private static final int NOTIFICATION_ID = 81;

    /** Shown on the app's screen: whether the port is open, or why it is not. */
    static volatile String state = "stopped";

    private HttpBridge server;

    @Override
    public void onCreate() {
        super.onCreate();
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID, "Phone bridge", NotificationManager.IMPORTANCE_LOW);
        channel.setShowBadge(false);
        NotificationManager manager =
                (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager != null) {
            manager.createNotificationChannel(channel);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        try {
            startForeground(NOTIFICATION_ID, notification("Starting on port " + Prefs.port(this)));
        } catch (Throwable ignored) {
            // running without a foreground notification beats not running at all
        }

        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }

        if (server != null) {
            server.close();
            server = null;
        }
        final HttpBridge started = new HttpBridge(
                Prefs.port(this), Prefs.ensureToken(this), Prefs.root(this),
                Build.MANUFACTURER + " " + Build.MODEL);
        server = started;
        started.start();
        state = "starting on port " + started.port();

        // The bind happens on the server thread, so report the result once it is known.
        Thread reporter = new Thread(new Runnable() {
            @Override
            public void run() {
                for (int i = 0; i < 150 && !started.listening()
                        && "nothing yet".equals(started.lastError()); i++) {
                    try {
                        Thread.sleep(10);
                    } catch (InterruptedException ignored) {
                        return;
                    }
                }
                state = started.listening()
                        ? "listening on port " + started.port()
                        : "not listening - " + started.lastError();
                updateNotification();
            }
        }, "bridge-state");
        reporter.setDaemon(true);
        reporter.start();

        // The https address is what the chat can actually use, so it is made here, not in
        // the activity: it has to survive the screen going off.
        Tunnel.start(this, started.port());
        Thread note = new Thread(new Runnable() {
            @Override
            public void run() {
                for (int i = 0; i < 90 && !Tunnel.up(); i++) {
                    try {
                        Thread.sleep(1000);
                    } catch (InterruptedException ignored) {
                        return;
                    }
                }
                updateNotification();
            }
        }, "bridge-tunnel-note");
        note.setDaemon(true);
        note.start();

        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        if (server != null) {
            server.close();
            server = null;
        }
        state = "stopped";
        Thread stopper = new Thread(new Runnable() {
            @Override
            public void run() {
                Tunnel.stop();
            }
        }, "bridge-tunnel-stop");
        stopper.setDaemon(true);
        stopper.start();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    /** The https address once the tunnel is up, otherwise the LAN address a browser can use. */
    private String address() {
        if (Tunnel.up()) {
            return Tunnel.url;
        }
        return Net.ip(this) + ":" + Prefs.port(this);
    }

    private void updateNotification() {
        try {
            NotificationManager manager =
                    (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (manager != null) {
                manager.notify(NOTIFICATION_ID, notification(address()));
            }
        } catch (Throwable ignored) {
        }
    }

    private Notification notification(String text) {
        Notification.Builder builder = new Notification.Builder(this, CHANNEL_ID);
        builder.setSmallIcon(android.R.drawable.ic_dialog_info);
        builder.setContentTitle("Phone Bridge");
        builder.setContentText(text);
        builder.setOngoing(true);
        builder.setShowWhen(false);
        builder.setContentIntent(PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        return builder.build();
    }
}
