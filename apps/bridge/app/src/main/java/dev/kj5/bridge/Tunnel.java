package dev.kj5.bridge;

import android.content.Context;
import android.os.Build;

import java.io.Closeable;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Gives the bridge an https address by itself: no Termux, no PC, no tunnel to type.
 *
 * FreeMilk only calls https addresses, and a phone on a WiFi has no certificate for its own
 * address, so the app downloads Cloudflare's `cloudflared` once, runs it as root from
 * /data/local/tmp with a quick tunnel to 127.0.0.1:8765, and reads the
 * `https://<words>.trycloudflare.com` it prints. Nothing else needs installing.
 */
final class Tunnel {

    private static final String BINARY = "/data/local/tmp/cloudflared";
    private static final String LOG = "/data/local/tmp/cloudflared.log";

    private static final Pattern ADDRESS =
            Pattern.compile("https://[a-z0-9-]+\\.trycloudflare\\.com");

    /** The https address; empty until the tunnel is up, and new on every start. */
    static volatile String url = "";

    /** What the tunnel is doing, shown on the app's screen. */
    static volatile String state = "off";

    private static volatile Thread worker;

    private Tunnel() {
    }

    static boolean up() {
        String current = url;
        return current != null && !current.isEmpty();
    }

    /** Downloads cloudflared when it is missing, starts it, waits for the address. */
    static void start(final Context context, final int port) {
        Thread running = worker;
        if (running != null && running.isAlive()) {
            return;
        }
        final Context app = context.getApplicationContext();
        Thread thread = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    // Qualified on purpose: inside this Runnable an unqualified call would
                    // resolve to Runnable.run(), not to the method below.
                    Tunnel.launch(app, port);
                } catch (Throwable t) {
                    state = "refused: " + t;
                }
            }
        }, "bridge-tunnel");
        thread.setDaemon(true);
        worker = thread;
        thread.start();
    }

    private static void launch(Context context, int port) throws Exception {
        url = "";
        if (!Prefs.root(context)) {
            state = "off - the tunnel needs the root shell";
            return;
        }
        state = "checking cloudflared";
        if (!installed()) {
            state = "downloading cloudflared (about 35 MB, once)";
            if (!install(context)) {
                state = "refused: cloudflared could not be installed";
                return;
            }
        }

        state = "starting the tunnel";
        Shell.run("rm -f " + LOG, true);
        Shell.run("( HOME=/data/local/tmp " + BINARY + " tunnel --no-autoupdate"
                + " --url http://127.0.0.1:" + port + " > " + LOG + " 2>&1 & )", true);

        for (int i = 0; i < 60; i++) {
            Thread.sleep(1000);
            String log = Shell.run("cat " + LOG + " 2>/dev/null", true).out;
            String found = find(log);
            if (found != null) {
                url = found;
                state = "up";
                return;
            }
            if (log.contains("ERR") || log.contains("failed to")) {
                state = "refused: " + firstLine(log);
                return;
            }
            if (i == 15) {
                state = "still starting the tunnel";
            }
        }
        state = "refused: no https address after 60 s";
    }

    static void stop() {
        url = "";
        state = "off";
        Shell.run("pkill -f cloudflared", true);
    }

    // ---------------------------------------------------------------- cloudflared

    private static boolean installed() {
        return Shell.run("test -x " + BINARY, true).code == 0;
    }

    private static boolean install(Context context) {
        File cache = new File(context.getCacheDir(), "cloudflared");
        if (cache.length() < 5_000_000 && !download(cache)) {
            return false;
        }
        Shell.Result copied = Shell.run("cp '" + cache.getAbsolutePath() + "' " + BINARY
                + " && chmod 755 " + BINARY, true);
        return copied.code == 0 && installed();
    }

    private static boolean download(File target) {
        HttpURLConnection connection = null;
        InputStream in = null;
        FileOutputStream out = null;
        try {
            connection = (HttpURLConnection) new URL(release()).openConnection();
            connection.setInstanceFollowRedirects(true);
            connection.setConnectTimeout(20000);
            connection.setReadTimeout(120000);
            connection.setRequestProperty("User-Agent", "kj5-phone-bridge");
            connection.connect();
            if (connection.getResponseCode() != 200) {
                state = "refused: download answered " + connection.getResponseCode();
                return false;
            }
            in = connection.getInputStream();
            out = new FileOutputStream(target);
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = in.read(buffer)) > 0) {
                out.write(buffer, 0, read);
            }
            out.flush();
            return true;
        } catch (Throwable t) {
            state = "refused: download " + t;
            return false;
        } finally {
            close(in);
            close(out);
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    /** The right build for this phone: the KJ5 is arm64, so the arm64 one. */
    private static String release() {
        String abi = "";
        String[] abis = Build.SUPPORTED_ABIS;
        if (abis != null && abis.length > 0) {
            abi = abis[0];
        }
        String name = "arm64-v8a".equals(abi) ? "cloudflared-linux-arm64" : "cloudflared-linux-arm";
        return "https://github.com/cloudflare/cloudflared/releases/latest/download/" + name;
    }

    private static String find(String log) {
        if (log == null || log.isEmpty()) {
            return null;
        }
        Matcher matcher = ADDRESS.matcher(log);
        return matcher.find() ? matcher.group() : null;
    }

    private static String firstLine(String text) {
        if (text == null) {
            return "unknown error";
        }
        for (String line : text.split("\n")) {
            String trimmed = line.trim();
            if (!trimmed.isEmpty()) {
                return trimmed.length() > 200 ? trimmed.substring(0, 200) : trimmed;
            }
        }
        return "unknown error";
    }

    private static void close(Closeable stream) {
        try {
            if (stream != null) {
                stream.close();
            }
        } catch (Throwable ignored) {
        }
    }
}
