# KJ5 Volume Lab

Working notes and module scaffolds for the **TECNO Spark 20 (KJ5, MT6769Z Helio G85)** —
how its volume actually works, from the volume keys down to the MTK HAL, and how the
HiOS volume panel is built — so we can ship modules that change it.

Everything below was read out of the real firmware, not from memory: the stock package
`KJ5_MT6768_IN_V621_MXML` (India, built 2023-10-26, Android 13 / HiOS 13,
TranSystemUI `13.0.5.063`, `ro.build.version.sdk=33`).

## Short version

| Layer | What it is on this phone |
| --- | --- |
| Volume keys | `PhoneWindowManager` → `AudioService.adjustSuggestedStream` (music by default) |
| Steps | `AudioService.MAX_STREAM_VOLUME = {15,15,15,15,15,15,15,15,15,15,15,15}` — **Transsion raised every stream to 15 steps** (AOSP: 5/7/7/15/7/7/…) |
| Loudness curve | `/vendor/etc/audio_policy_volumes.xml` — dB (millibel) per index 0–100, per stream × device category |
| Routing | `/vendor/etc/audio_policy_configuration.xml` (includes the two volume table files) |
| HAL | `/vendor/lib64/hw/audio.primary.mt6768.so`, `audio.primary.default.so`, MTK `audio_param` |
| Panel UI | `/system_ext/priv-app/TranSystemUI/TranSystemUI.apk` → `com.transsion.systemui.volume.TrVolumeDialogImpl` (HiOS replacement of AOSP `VolumeDialogImpl`) |
| Hidden mode | "Big volume" — two steps **above** max, gated by `persist.audio.bigvolume.enabled` + `persist.audio.bigvolume.switch` (both default `false`) |

Details: [docs/rom.md](docs/rom.md) (the package), [docs/volume-stack.md](docs/volume-stack.md)
(audio + curves), [docs/volume-ui.md](docs/volume-ui.md) (the panel and its hooks), and
[docs/phone-access.md](docs/phone-access.md) (how the phone reaches whoever fixes the pill:
pasted lines, a shell bridge, or adb).

## What is in here

```
docs/            inspection notes (ROM layout, audio stack, panel UI, glass HUD design)
                 + phone-access.md — how the phone reaches whoever fixes the pill
tools/           lpunpack_mtk.py — pure-Python sparse + MTK logical-partition unpacker
                 (this is what actually pulled system/vendor/product out of super.img)
                 phone_bridge.py — one shell command per HTTP request, for live debugging
apps/
  glassvolume/         the liquid-glass volume pill (plain Java, no resources, no deps)
  bridge/              Phone Bridge: a WiFi shell bridge for the chat (token, su, OpenAPI)
modules/
  kj5-glass-volume/    KernelSU module: installs the pill, hides the HiOS panel, Action
                       button toggles it — live, works with temporary root
  kj5-volume-boost/    Magisk module, props only — flips the big-volume gate
  kj5-volume-overlay/  RRO overlay sources — kills the EU/AU safe-volume warning
xposed/
  kj5-volume-hooks/    LSPosed module sources — hook the panel + the step table
.github/workflows/     builds the pill APK + module zip, the overlay and the Xposed module
```

## The liquid-glass pill (KJ5 Glass Volume)

The HiOS panel is replaced, not restyled: `Settings.System disable_volume_dialog = 1` hides it
live (SystemUI's `VolumeDialogControllerImpl` watches that key), and an overlay app draws an
iOS-style **vertical** liquid-glass pill at the screen edge instead — drag it up and down to
change the volume. Details in [docs/glass-volume-ui.md](docs/glass-volume-ui.md).

The pill is fed three ways, because the first run on the phone showed the broadcast and the
settings observer alone do not always fire: `VOLUME_CHANGED_ACTION`, a `ContentObserver` on the
`volume_*` settings keys, and a 200 ms level poll that reads `AudioManager` directly. The app's
screen shows which one produced the last trigger.

- Flash `KJ5_GlassVolume_ksu.zip` (CI artifact) in KernelSU, press **Action**.
- Action installs the app (always — CI signs each build with a fresh key), grants the overlay
  appop, starts the pill and only then hides the HiOS panel. Press again to go back. No reboot
  at any point — temporary root is enough.
- The setting and the installed app both survive a reboot, so the pill keeps working after
  root is gone.

The HiOS panel is hidden only while the pill can actually be drawn: `HudService` writes the
switch when it can draw and puts the panel back when it stops or cannot attach, and Action
checks `dumpsys activity services` before writing it — so a volume key always shows either
the pill or the HiOS panel, never nothing.

## Phone Bridge (getting the agent onto the phone)

`apps/bridge` is a second app and the whole bridge in one: a token-protected HTTP server on
the phone that runs one shell command per request through KernelSU's `su`, plus its own
**https address** — it downloads cloudflared once, runs it as root and tunnels it to the local
server, because the chat only calls https and the phone has no certificate for its WiFi
address. Install it from the same CI artifact, open it, grant root once, then add the base URL
and OpenAPI document it shows in FreeMilk's Integrations tab (header `X-Api-Key` = its random
token) — and the chat can read `logcat`/`dumpsys` and change the phone without a cable.
**Copy the connection details** puts the three lines on the clipboard and **Test the bridge
here** proves `su` works. Details in [docs/phone-access.md](docs/phone-access.md), code in
[apps/bridge/README.md](apps/bridge/README.md).

## The four levers a module can pull

1. **Props (Magisk, safe).** `persist.audio.bigvolume.enabled=true` and
   `persist.audio.bigvolume.switch=true` make `TrVolumeDialogImpl.isBigVolumeOn()` true,
   which extends the slider two steps past max (`level == levelMax + 2`) and lets
   `setStreamVolume()` push a level above the reported maximum.
2. **Files (Magisk).** Replace `/vendor/etc/audio_policy_volumes.xml` (or
   `default_volume_tables.xml`) with a retuned curve — e.g. lift the music-speaker curve
   from `1:−58 dB … 100:0 dB` to something flatter at the bottom, or trim the top.
3. **Code (LSPosed).** Hook `TrVolumeDialogImpl` (panel behaviour, big-volume gate,
   mute-timer, ringer drawer) and `com.android.server.audio.AudioService`
   (`MAX_STREAM_VOLUME` static int[] — 15 → 30 gives finer steps).
4. **Overlay (RRO, framework only).** `config_safe_media_volume_enabled`,
   `config_safe_media_disable_on_volume_up`, `config_handleVolumeKeysInWindowManager`
   are plain framework-res bools and can be overridden by an overlay APK.

Note that TranSystemUI's own resources are **name-obfuscated** (`res/-xA.xml`, `res/VoL.xml`,
4,514 binary XMLs) — an RRO cannot target them by name, so panel changes go through code
hooks or an APK repack.

## Status

- [x] Stock ROM downloaded and unpacked (super.img → 22 logical partitions → EROFS trees)
- [x] Volume stack and panel UI documented
- [x] Magisk module v0.1 (props)
- [x] Vertical liquid-glass pill app + KernelSU module (builds green in CI; `disable_volume_dialog`
      verified in the decompiled SystemUI)
- [x] Phone access note + the app's **Copy the diagnosis report** / **How to give the agent
      access to this phone** buttons (`docs/phone-access.md`, `tools/phone_bridge.py`)
- [x] Phone Bridge app: WiFi HTTP bridge with a token, `su`, `/sh` + `/openapi.json`
      (`apps/bridge`, built by CI into the `kj5-volume` artifact)
- [ ] Pill checked on the phone: appear on key press (poll path), size, edge, feel
- [ ] Generated `audio_policy_volumes.xml` with retuned curves (needs the module to ship a
      full file — see `modules/kj5-volume-boost/README.md`)
- [ ] Overlay + Xposed APKs built and tested on the device
