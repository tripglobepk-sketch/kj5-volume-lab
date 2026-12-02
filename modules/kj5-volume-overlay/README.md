# KJ5 Volume Overlay (RRO)

A tiny runtime-resource-overlay APK that turns off the framework's **safe volume**
(hearing-protection) prompt on this ROM, so the music slider reaches its top without the
"high volume — press OK" step.

It overrides two framework bools that were verified to exist in this build's
`framework-res.apk`:

| resource | value | effect |
| --- | --- | --- |
| `config_safe_media_volume_enabled` | `false` | no warning dialog, no forced lower ceiling |
| `config_safe_media_disable_on_volume_up` | `true` | volume-up keeps meaning "unlock" for anything that still checks |

`config_handleVolumeKeysInWindowManager` is intentionally **not** overridden — changing it
would move volume-key handling between `PhoneWindowManager` and apps.

## Build

```bash
# local, with an Android SDK (build-tools + one platform)
./build.sh                       # -> build/overlay-unsigned.apk, signed in place

# or let CI do it: .github/workflows/build.yml builds and uploads it
```

## Install

```bash
adb install -r build/overlay-unsigned.apk
adb shell cmd overlay enable --user 0 dev.kj5.volume.overlay
adb shell cmd overlay list | grep kj5          # [x] dev.kj5.volume.overlay
```

If `cmd overlay enable` refuses (some builds require overlays that target `android` to live
on a system partition):

```bash
# Magisk module route
mkdir -p modules/kj5-volume-overlay/system/product/overlay
cp build/overlay-unsigned.apk modules/kj5-volume-overlay/system/product/overlay/Kj5VolumeOverlay.apk
# add module.prop (id=kj5_volume_overlay, ...) and zip it, install, reboot
```

Disable/revert with `adb shell cmd overlay disable --user 0 dev.kj5.volume.overlay` (or by
deleting the overlay file and rebooting).

## What an overlay cannot do here

The volume panel itself (`TranSystemUI`) is out of reach: every resource name in that APK
is obfuscated (`res/-xA.xml`, `res/VoL.xml`), and RRO needs the real name. Panel changes go
through [../../xposed/kj5-volume-hooks](../../xposed/kj5-volume-hooks) or an APK repack
pinned to one SystemUI build.
