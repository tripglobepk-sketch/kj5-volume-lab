# Phone Bridge (app)

One app that connects a chat to this phone over WiFi, with root, and without Termux or a PC:

- it runs a **token-protected HTTP server** on the phone, and every request runs **one
  shell command** through KernelSU's `su` — so `logcat`, `dumpsys` and `settings` are readable
  and the phone is writable from the chat;
- it makes its own **https address**: FreeMilk only calls `https://`, and a phone on a WiFi has
  no certificate for its own address, so the app downloads Cloudflare's `cloudflared` once
  (about 35 MB), runs it as root from `/data/local/tmp` with a quick tunnel to
  `127.0.0.1:8765`, and reads the `https://<words>.trycloudflare.com` it prints.

```
app/src/main/java/dev/kj5/bridge/
  MainActivity   the https address, the token, Start/Stop, Copy, restart, "Test the bridge here"
  BridgeService  the foreground service that owns the server and the tunnel
  HttpBridge     the server: /openapi.json, /ping, POST /sh
  Tunnel         cloudflared: download once, run as root, read the https address
  Shell          one command through su (or sh), both streams drained, 20 000 chars kept
  Net            the phone's address on the WiFi, for the LAN line and the tunnel target
  Prefs          the port, the random token, and the su / sh switch
  OpenApi        the document served at /openapi.json
```

## Use

1. Install `app-debug.apk` from the CI artifact `kj5-volume` (or `gradle assembleDebug`).
2. Open **Phone Bridge**; it starts the server and the tunnel by itself. KernelSU asks for
   root the first time `su` runs — grant it to **Phone Bridge**. **Test the bridge here**
   proves it with `uid=0(root)`.
3. Wait for `Base URL (https): https://…trycloudflare.com` (the first run downloads
   cloudflared; the tunnel takes ~10 s after that), then **Copy the connection details** and
   add them in FreeMilk: **Integrations → Add web API**, that base URL, its
   `/openapi.json`, header `X-Api-Key` = the token.

The address is new on every start, so add it again after **Restart** — a fixed hostname
needs a named Cloudflare tunnel (a free account and a domain), which this app does not use.
The LAN line (`http://192.168.0.105:8765`) still answers from a browser on the same WiFi, and
curl works against either:

```bash
curl -s -H 'X-Api-Key: <token>' -d '{"cmd":"getprop ro.product.model"}' \
     http://192.168.0.105:8765/sh
```

## The two endpoints

| Request | Answer |
| --- | --- |
| `GET /openapi.json` | the document (no token: it holds no secret) |
| `GET /ping` | `{"ok":true,"root":true,"device":"TECNO KJ5","port":8765}` |
| `POST /sh` `{"cmd":"dumpsys audio"}` | `{"code":0,"out":"…","err":""}` |

`/sh` keeps the last 20 000 characters of each stream and gives up after 25 s (`code 124`).

## Security

The token is the only lock on a root shell: keep it random (**Restart** makes a new one only
if the token is reset in the app; it survives a restart), only run the bridge on a WiFi you
trust, and **Stop** it when you are done — Stop closes the port and kills cloudflared. The
quick tunnel is a public address guarded by that token.

## Build

```bash
cd apps/bridge
gradle assembleDebug        # -> app/build/outputs/apk/debug/app-debug.apk
```

CI builds it and adds the APK to the `kj5-volume` artifact — see
[`.github/workflows/build.yml`](../../.github/workflows/build.yml).
