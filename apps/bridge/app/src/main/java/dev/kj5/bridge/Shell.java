package dev.kj5.bridge;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/**
 * Runs one shell command and collects its output. With root it goes through KernelSU's
 * `su -c`, which is what gives access to logcat, dumpsys and settings; without root it is
 * a plain `sh -c` and most of those are refused.
 *
 * Both streams are drained on their own thread, so a command that writes a lot to stderr
 * cannot deadlock on a full pipe.
 */
final class Shell {

    /** The tail kept of each stream, so one `logcat` cannot exhaust the heap. */
    static final int LIMIT = 20000;

    private static final int KEEP = 512 * 1024;
    private static final long TIMEOUT_S = 25;

    static final class Result {
        final int code;
        final String out;
        final String err;

        Result(int code, String out, String err) {
            this.code = code;
            this.out = out;
            this.err = err;
        }
    }

    private Shell() {
    }

    static Result run(String command, boolean root) {
        Process process;
        try {
            process = new ProcessBuilder(root
                    ? new String[]{"su", "-c", command}
                    : new String[]{"sh", "-c", command}).start();
        } catch (Throwable t) {
            return new Result(127, "", "could not start: " + t);
        }

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        Thread readerOut = pump(process.getInputStream(), out);
        Thread readerErr = pump(process.getErrorStream(), err);

        boolean timedOut = false;
        try {
            if (!process.waitFor(TIMEOUT_S, TimeUnit.SECONDS)) {
                timedOut = true;
                process.destroy();
            }
        } catch (Throwable ignored) {
        }
        join(readerOut);
        join(readerErr);

        String text = tail(out.toByteArray());
        String error = tail(err.toByteArray());
        if (timedOut) {
            error = "timed out after " + TIMEOUT_S + " s" + (error.isEmpty() ? "" : "\n" + error);
            return new Result(124, text, error);
        }
        return new Result(exit(process), text, error);
    }

    private static int exit(Process process) {
        try {
            return process.exitValue();
        } catch (Throwable t) {
            return 0;
        }
    }

    private static Thread pump(final InputStream in, final ByteArrayOutputStream sink) {
        Thread thread = new Thread(new Runnable() {
            @Override
            public void run() {
                byte[] buffer = new byte[8192];
                while (true) {
                    int read;
                    try {
                        read = in.read(buffer);
                    } catch (Throwable t) {
                        return;
                    }
                    if (read <= 0) {
                        return;
                    }
                    int room = KEEP - sink.size();
                    if (room > 0) {
                        sink.write(buffer, 0, Math.min(read, room));
                    }
                    // Past KEEP the pipe is still drained, just not kept: a full pipe
                    // would block the command until the timeout.
                }
            }
        }, "bridge-sh");
        thread.setDaemon(true);
        thread.start();
        return thread;
    }

    private static void join(Thread thread) {
        try {
            thread.join(1500);
        } catch (Throwable ignored) {
        }
    }

    private static String tail(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return "";
        }
        String text = new String(bytes, StandardCharsets.UTF_8);
        if (text.length() <= LIMIT) {
            return text;
        }
        return "..." + text.substring(text.length() - LIMIT);
    }
}
