# Replacing the HiOS panel with a liquid-glass pill

Goal: the volume keys show an iOS-style translucent slider instead of the HiOS panel, on a
phone that only ever has **temporary root** (no reboot, no `/system` writes, no Zygisk/LSPosed).

## Why not the obvious routes

| Route | Why it fails here |
| --- | --- |
| RRO overlay on `TranSystemUI` | every resource name in that APK is obfuscated (`res/-xA.xml`, `res/VoL.xml`) — an overlay item needs the real name |
| Repack `TranSystemUI.apk` | SystemUI runs as `com.android.systemui` under a shared UID with platform-level permissions; a re-signed APK breaks that and boot-loops the UI |
| LSPosed hook of `TrVolumeDialogImpl` | needs Zygisk active at boot — impossible with temporary root |
| Just draw on top | the HiOS panel would still appear underneath |

## What actually works: `Settings.System disable_volume_dialog`

`TranSystemUI` keeps AOSP's `VolumeDialogControllerImpl`, and that class reads and *watches* a
system setting for exactly this purpose. From the decompiled stock APK:

```java
// VolumeDialogControllerImpl, constructor
Uri uriFor = Settings.System.getUriFor("disable_volume_dialog");
this.mDisableDialogObserver = new Cfor.Cdo(this, new Handler(), 2);
...
applicationContext.getContentResolver().registerContentObserver(uriFor, true, this.mDisableDialogObserver);
this.mDisableDialog = Settings.System.getInt(applicationContext.getContentResolver(),
        "disable_volume_dialog", 0) != 0;
```

and the gate that decides whether the panel is allowed to show:

```java
return (i2 == 0 || i2 == 3 || !this.mDeviceInteractive || (i & 1) == 0
        || !this.mShowVolumeDialog || this.mDisableDialog) ? false : true;
```

So `settings put system disable_volume_dialog 1` hides the panel **immediately** (the
ContentObserver updates `mDisableDialog` live — no SystemUI restart, no reboot), and the value
lives in the settings database, so it survives a reboot and the loss of root.

That is the whole trick. The rest is drawing.

## The two pieces

```
apps/glassvolume/             the HUD: overlay window + Canvas-drawn pill
modules/kj5-glass-volume/     KernelSU module: installs the app, flips the setting,
                              Action button toggles the whole thing
```

`action.sh` (the Action button) does, in order:

1. `pm install -r -g app/GlassVolume.apk` when the APK is newer than the install stamp
2. `appops set dev.kj5.glassvolume SYSTEM_ALERT_WINDOW allow`
3. `appops set dev.kj5.glassvolume WRITE_SETTINGS allow` (lets the app restore the panel itself)
4. `pm grant dev.kj5.glassvolume android.permission.POST_NOTIFICATIONS`
5. `settings put system disable_volume_dialog 1`
6. `am start-foreground-service -n dev.kj5.glassvolume/.HudService`, falling back to opening
   the app if the service is refused

Pressing it again stops the service and writes `disable_volume_dialog 0`. `uninstall.sh`
does the same and removes the app.

## The pill

`GlassView` is a single custom `View`, drawn with `Canvas` primitives — no drawables, no
layouts, no resources anywhere in the APK:

| Part | How it is drawn |
| --- | --- |
| body | rounded rect, vertical gradient `#66FFFFFF → #1FFFFFFF`, radius = height/2 |
| liquid sheen | second rounded rect with a diagonal `#4DFFFFFF → transparent` gradient over the top 62 % |
| rim | 1.1 dp stroke, `#59FFFFFF` |
| track | 7 dp rounded bar, `#33FFFFFF` |
| fill | rounded bar, horizontal gradient `#FFFFFFFF → #B3CDE9FF` (cool white → pale blue) |
| knob | 14 dp radial glow + 4.4 dp white dot + 2.1 dp blue core |
| glyph | speaker path + two arcs, 1.5 dp round caps |

Window: `TYPE_APPLICATION_OVERLAY`, `FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL |
FLAG_LAYOUT_IN_SCREEN`, bottom-centre, 62 dp tall, 300 dp wide by default. While hidden it is
`INVISIBLE` **and** `FLAG_NOT_TOUCHABLE`, so it never swallows a touch.

On Android 12+ it also asks for `LayoutParams.setBlurBehindRadius(48)` inside a try/catch: if
the ROM implements window blur you get a real frosted backdrop, otherwise the translucency is
the glass. Nothing breaks either way.

Animation: appears with alpha 0 → configured opacity and scale 0.92 → 1 over 180 ms, hides after
a configurable delay (default 2.2 s), fill follows the finger with no easing while dragging and
springs otherwise.

## Following the volume

Two independent sources, so one of them always fires:

1. `android.media.VOLUME_CHANGED_ACTION` (the broadcast `AudioService` sends on every change,
   from keys, apps or the shade) carrying `EXTRA_VOLUME_STREAM_TYPE` / `EXTRA_VOLUME_STREAM_VALUE`.
2. A `ContentObserver` on the `Settings.System` keys `volume_music`, `volume_ring`,
   `volume_notification`, `volume_alarm`, `volume_voice`, `volume_system`,
   `volume_bluetooth_sco`, `volume_accessibility`.

Our own `setStreamVolume()` would otherwise re-enter the first path, so it sets a 450 ms
suppression window while dragging.

## Temporary root, in practice

| Moment | Root needed? |
| --- | --- |
| installing the app, granting the two appops, writing the setting | yes (the Action button) |
| showing the pill, dragging it, changing volume | no — plain app + overlay permission |
| turning it off again from the app's Stop button | no — it holds WRITE_SETTINGS, granted once by Action |
| after a reboot | no — the app is installed and the setting is stored |

## Recovery

If anything goes wrong, the volume keys keep working — only the panel is hidden. Restore it
with the Action button again, or in any root shell:

```sh
settings put system disable_volume_dialog 0
```

## Status / not verified yet

Written and reviewed against the decompiled SystemUI and the framework APIs, but not compiled
or run on the device yet: the APK build (CI), the first `am start-foreground-service`, and how
the pill looks on the Spark 20's 720 × 1612 panel are all still to be checked. The two things
most likely to need a tweak on first run are the blur availability (cosmetic) and the
auto-start path for `am start-foreground-service` on a freshly installed package (the script
falls back to opening the app).
