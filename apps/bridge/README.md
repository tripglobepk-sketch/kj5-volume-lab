# Phone Bridge (app)

An HTTP bridge on the phone's WiFi, for a chat that has no cable and no adb. It runs **one
shell command per request** through KernelSU's `su`, so whoever fixes the volume pill can read
`logcat`, `dumpsys` and `settings` — and change the phone — while sitting in a chat.

```
app/src/main/java/dev/kj5/bridge/
  MainActivity   address, port, token, Start/Stop, "Test the bridge here"
  BridgeService  the foreground service that owns the server thread
  HttpBridge     the server: /openapi.json, /ping, POST /sh
  Shell          one command through su (or sh), both streams drained, 20 000 chars kept
  Net            the phone's address on the WiFi it is joined to
  OpenApi        the document served at /openapi.json
```

## Use

1. Install `app-debug.apk` from the CI artifact `kj5-volume` (or build it, below).
2. Open **Phone Bridge**. It starts the bridge and shows the address, the port (8765), a random
   48-character token, and whether commands go through `su`.
3. KernelSU asks for root the first time a command runs — grant it to **Phone Bridge**. The
   **Test the bridge here** button proves it: it prints `uid=0(root)`.
4. In FreeMilk: **Integrations → Add web API**, base URL `http://<address>:8765`, OpenAPI
   document `http://<address>:8765/openapi.json`, header `X-Api-Key` = the token. **Copy the
   connection details** puts exactly those three lines on the clipboard.

Both the phone and the other device have to be on the same WiFi, and the phone has to stay
awake — the bridge runs in a foreground service, so the ROM keeps it alive.

## The two endpoints

| Request | Answer |
| --- | --- |
| `GET /openapi.json` | the document (no token: it holds no secret) |
| `GET /ping` | `{"ok":true,"root":true,"device":"TECNO KJ5","port":8765}` |
| `POST /sh` `{"cmd":"dumpsys audio"}` | `{"code":0,"out":"…","err":""}` |

`/sh` keeps the last 20 000 characters of each stream and gives up after 25 s (`code 124`).
A token in the URL also works (`?key=…`), which is what a browser or `curl` needs:

```bash
curl -s -H 'X-Api-Key: <token>' -d '{"cmd":"getprop ro.product.model"}' \
     http://192.168.1.5:8765/sh
curl -s 'http://192.168.1.5:8765/ping?key=<token>'
```

## Security

The token is the only lock on a root shell: keep it random (**New token** does), only run the
bridge on a WiFi you trust, and stop it (**Stop the bridge**) when you are done. Without a
token the bridge answers nothing at all — an open root shell is worse than no bridge.

If FreeMilk refuses a plain `http://` address (or an address on the local network), tunnel it:
`adb`-less routes are in [docs/phone-access.md](../../docs/phone-access.md).

## Build

```bash
cd apps/bridge
gradle assembleDebug        # -> app/build/outputs/apk/debug/app-debug.apk
```

CI builds it and adds the APK to the `kj5-volume` artifact — see
[`.github/workflows/build.yml`](../../.github/workflows/build.yml).
