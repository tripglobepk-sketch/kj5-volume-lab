# Giving whoever fixes the pill access to the phone

This repo gets fixed from a chat that has **no terminal, no USB and no adb**: its tools are
files, git/GitHub, the web, a browser, and whatever integration is added in FreeMilk's
Integrations tab. So the phone reaches that chat four ways, from no setup to a full shell:
[`apps/bridge`](../apps/bridge/README.md) runs the bridge on the phone itself over WiFi, and
the volume pill's **Copy the diagnosis report** button needs no root at all.

## 0. No setup: paste a few lines

Termux (or `adb shell` from a PC) and paste the output back into the chat:

```sh
su -c 'settings get system disable_volume_dialog'
su -c 'dumpsys activity services dev.kj5.glassvolume | head -40'
su -c 'pm list packages -U dev.kj5.glassvolume'
su -c 'appops get dev.kj5.glassvolume SYSTEM_ALERT_WINDOW'
su -c 'dumpsys window windows | grep -i glassvolume'
su -c 'logcat -d -b main,crash -s AndroidRuntime:E GlassVolume:V "*:S" | tail -80'
```

Those answer "is the service up, is the window on screen, and why not" — the three things the
code alone cannot tell.

**Copy the diagnosis report** in the app collects what a plain app can read (permissions, the
panel switch, the last trigger, the window result, every stream level), so it needs no root and
can be pasted as it is.

A screenshot works the same way, as a file the chat can look at:

```sh
su -c 'screencap -p /sdcard/Download/shot.png'
```

Copy `shot.png` into this project (`shots/shot.png`), commit and push: a picture in the
project is shown in the chat.

## 1. The app: KJ5 Phone Bridge

[`apps/bridge`](../apps/bridge) is one app that does the whole thing: a token-protected HTTP
server on the phone that runs one shell command per request through KernelSU's `su`, plus its
own **https address**, because FreeMilk only calls `https://` and the phone has no certificate
for its address on the WiFi. The app downloads Cloudflare's `cloudflared` once, runs it as root
from `/data/local/tmp` with a quick tunnel to `127.0.0.1:8765`, and reads the
`https://<words>.trycloudflare.com` it prints. No Termux, no PC, nothing to type.

Install `app-debug.apk` from the CI artifact `kj5-volume`, open **Phone Bridge**, grant root
the first time `su` runs, and the screen shows:

```
Base URL (https): https://random-words-1234.trycloudflare.com
OpenAPI document: https://random-words-1234.trycloudflare.com/openapi.json
Token (X-Api-Key): 3f9c…
Bridge: listening on port 8765
LAN (a browser only): http://192.168.0.105:8765
```

**Copy the connection details** puts the first three lines on the clipboard; add them in
FreeMilk's Integrations tab (web API). **Test the bridge here** prints `uid=0(root)` once
root works, so a bridge that cannot run a command says so on the phone instead of in the chat.
**Stop** closes the port and kills cloudflared, **Restart** gets a new https address (the
quick tunnel's address changes on every start), and the checkbox switches between `su` and a
plain `sh`.

The first start takes a little longer: cloudflared is downloaded once (about 35 MB) and the
tunnel takes ~10 s to print its address.

## 2. A shell bridge in Termux: the same, without an APK

[`../tools/phone_bridge.py`](../tools/phone_bridge.py) is one file, standard library only. It
runs one shell command per HTTP request, through KernelSU's `su`, and it is bound to
`127.0.0.1` only. In Termux:

```sh
pkg install python cloudflared openssl
git clone https://github.com/tripglobepk-sketch/kj5-volume-lab
cd kj5-volume-lab
BRIDGE_KEY=$(openssl rand -hex 24) BRIDGE_ROOT=su python tools/phone_bridge.py
# in a second Termux session:
cloudflared tunnel --url http://127.0.0.1:8765
```

`cloudflared` prints `https://<something>.trycloudflare.com`. Then in FreeMilk:
**Integrations → Add web API**, base URL that address, OpenAPI document
`https://<something>.trycloudflare.com/openapi.json`, header `X-Api-Key` with `BRIDGE_KEY`.

From then on the chat can call `POST /sh` with `{"cmd": "dumpsys activity services
dev.kj5.glassvolume"}` and read the answer, so it can drive the whole diagnosis — and even
change the phone live — instead of asking for each line.

Termux needs the root grant once (KernelSU asks the first time `su` runs from it). With
`BRIDGE_ROOT=sh` the same bridge works without root, but then `logcat`, `dumpsys` and
`settings put` are mostly refused.

**Security:** that URL is a root shell on the internet. The key is the only lock, so generate
it as above, keep the tunnel up only while working, and stop `cloudflared` (Ctrl-C) afterwards.
Never reuse a key: anyone with URL and key has root on the phone.

## 3. ADB over a PC, tunneled

To keep the phone's shell off the internet, run the bridge on a PC that has `adb` and the phone
on USB (or wireless debugging): the one command becomes `adb shell "$cmd"` (`adb shell su -c
"$cmd"` for a root shell), wrapped in the same shape behind the same tunnel and OpenAPI
document. Slower than option 1, but `adb` gives `logcat`, `dumpsys`, `settings`, `screencap`
and `am` even on an unrooted phone. A ready-made MCP server for adb works too: anything that
answers over HTTPS can be added in the Integrations tab (`Add MCP Server…`, its https address,
its key).

## 4. GitHub only: the loop that already works

Code, CI, artifact, flash. Each round is a push and a flash, so minutes instead of seconds, and
everything the code cannot check (does the pill appear, how big, does the drag feel right) has
to come back as a sentence, a report or a screenshot in the project.
