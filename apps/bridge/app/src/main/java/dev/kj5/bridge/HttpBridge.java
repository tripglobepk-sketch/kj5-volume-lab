package dev.kj5.bridge;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * The bridge itself: a tiny HTTP server with /openapi.json, /ping and POST /sh.
 *
 * No dependencies - a ServerSocket, one request per connection, and org.json from the
 * framework. Every request except /openapi.json needs the token in X-Api-Key (or ?key=),
 * because /sh is a shell on the phone.
 */
final class HttpBridge extends Thread {

    private static final int MAX_BODY = 64 * 1024;

    private final int port;
    private final String token;
    private final boolean root;
    private final String device;

    private volatile ServerSocket server;
    private volatile boolean running;
    private volatile String lastError = "nothing yet";

    HttpBridge(int port, String token, boolean root, String device) {
        this.port = port;
        this.token = token == null ? "" : token;
        this.root = root;
        this.device = device;
        setDaemon(true);
        setName("phone-bridge");
    }

    int port() {
        return port;
    }

    boolean listening() {
        return running;
    }

    String lastError() {
        return lastError;
    }

    @Override
    public void run() {
        try {
            ServerSocket socket = new ServerSocket();
            socket.setReuseAddress(true);
            socket.bind(new InetSocketAddress(port));
            server = socket;
            running = true;
            lastError = "none";
        } catch (Throwable t) {
            lastError = "port " + port + ": " + t;
            return;
        }
        while (running) {
            Socket client = null;
            try {
                client = server.accept();
                serve(client);
            } catch (Throwable t) {
                lastError = String.valueOf(t);
            } finally {
                if (client != null) {
                    try {
                        client.close();
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
    }

    void close() {
        running = false;
        try {
            if (server != null) {
                server.close();
            }
        } catch (Throwable ignored) {
        }
    }

    // ---------------------------------------------------------------- one request

    private void serve(Socket client) throws Exception {
        client.setSoTimeout(30000);
        InputStream in = new BufferedInputStream(client.getInputStream());
        OutputStream out = client.getOutputStream();

        String request = line(in);
        if (request == null || request.isEmpty()) {
            return;
        }
        String[] head = request.split(" ");
        if (head.length < 2) {
            respond(out, 400, "{\"error\":\"bad request line\"}");
            return;
        }
        String method = head[0].toUpperCase(Locale.ROOT);
        String target = head[1];
        int mark = target.indexOf('?');
        String query = mark >= 0 ? target.substring(mark + 1) : "";
        String path = mark >= 0 ? target.substring(0, mark) : target;

        int length = 0;
        String key = null;
        while (true) {
            String header = line(in);
            if (header == null || header.isEmpty()) {
                break;
            }
            int colon = header.indexOf(':');
            if (colon < 0) {
                continue;
            }
            String name = header.substring(0, colon).trim().toLowerCase(Locale.ROOT);
            String value = header.substring(colon + 1).trim();
            if (name.equals("content-length")) {
                try {
                    length = Integer.parseInt(value);
                } catch (Throwable ignored) {
                    length = 0;
                }
            } else if (name.equals("x-api-key")) {
                key = value;
            }
        }
        String body = length > 0 ? readBody(in, Math.min(length, MAX_BODY)) : "";

        // The document holds no secret, so the Integrations tab can fetch it without the
        // key; every other request needs it.
        if (method.equals("GET") && path.equals("/openapi.json")) {
            respond(out, 200, OpenApi.SPEC);
            return;
        }
        if (!allowed(key, query)) {
            respond(out, 401, "{\"error\":\"X-Api-Key missing or wrong\"}");
            return;
        }
        if (method.equals("GET") && path.equals("/ping")) {
            ping(out);
            return;
        }
        if (method.equals("POST") && path.equals("/sh")) {
            shell(out, body);
            return;
        }
        respond(out, 404, "{\"error\":\"only /openapi.json, /ping and POST /sh\"}");
    }

    /** No token in the app means no way in at all, which is safer than an open shell. */
    private boolean allowed(String key, String query) {
        if (token.isEmpty()) {
            return false;
        }
        return token.equals(key) || token.equals(param(query, "key"));
    }

    private void shell(OutputStream out, String body) throws Exception {
        String command = "";
        try {
            command = new JSONObject(body).optString("cmd", "");
        } catch (Throwable ignored) {
            command = "";
        }
        if (command.trim().isEmpty()) {
            respond(out, 400, "{\"error\":\"cmd is required\"}");
            return;
        }
        Shell.Result result = Shell.run(command, root);
        JSONObject answer = new JSONObject();
        answer.put("code", result.code);
        answer.put("out", result.out);
        answer.put("err", result.err);
        respond(out, 200, answer.toString());
    }

    private void ping(OutputStream out) throws Exception {
        JSONObject answer = new JSONObject();
        answer.put("ok", true);
        answer.put("root", root);
        answer.put("device", device);
        answer.put("port", port);
        respond(out, 200, answer.toString());
    }

    // ---------------------------------------------------------------- plumbing

    private static void respond(OutputStream out, int code, String json) {
        try {
            byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
            String head = "HTTP/1.1 " + code + " " + reason(code) + "\r\n"
                    + "Content-Type: application/json; charset=utf-8\r\n"
                    + "Content-Length: " + bytes.length + "\r\n"
                    + "Connection: close\r\n\r\n";
            out.write(head.getBytes(StandardCharsets.UTF_8));
            out.write(bytes);
            out.flush();
        } catch (Throwable ignored) {
        }
    }

    private static String reason(int code) {
        switch (code) {
            case 200:
                return "OK";
            case 400:
                return "Bad Request";
            case 401:
                return "Unauthorized";
            case 404:
                return "Not Found";
            default:
                return "Error";
        }
    }

    private static String line(InputStream in) {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        int read = -1;
        try {
            while ((read = in.read()) != -1) {
                if (read == '\n') {
                    break;
                }
                if (read != '\r') {
                    buffer.write(read);
                }
                if (buffer.size() > 8192) {
                    break;
                }
            }
        } catch (Throwable t) {
            return null;
        }
        if (read == -1 && buffer.size() == 0) {
            return null;
        }
        return new String(buffer.toByteArray(), StandardCharsets.UTF_8);
    }

    private static String readBody(InputStream in, int length) {
        byte[] buffer = new byte[length];
        int read = 0;
        try {
            while (read < length) {
                int step = in.read(buffer, read, length - read);
                if (step <= 0) {
                    break;
                }
                read += step;
            }
        } catch (Throwable ignored) {
        }
        return new String(buffer, 0, read, StandardCharsets.UTF_8);
    }

    private static String param(String query, String name) {
        if (query == null || query.isEmpty()) {
            return null;
        }
        for (String pair : query.split("&")) {
            int equals = pair.indexOf('=');
            if (equals <= 0) {
                continue;
            }
            if (!pair.substring(0, equals).equals(name)) {
                continue;
            }
            String value = pair.substring(equals + 1);
            try {
                return java.net.URLDecoder.decode(value, "UTF-8");
            } catch (Throwable t) {
                return value;
            }
        }
        return null;
    }
}
