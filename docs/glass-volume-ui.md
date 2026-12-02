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

1. `pm install -r -g app/GlassVolume.apk` — always, because CI signs every debug build
   with a fresh key: installing over the previous build fails with
   `INSTALL_FAILED_UPDATE_INCOMPATIBLE`, which leaves the old APK on the phone (the pill
   from the previous flash, i.e. a pill that never appears). On failure the script
   uninstalls and installs again.
2. `appops set dev.kj5.glassvolume SYSTEM_ALERT_WINDOW allow`
3. `appops set dev.kj5.glassvolume WRITE_SETTINGS allow` (lets the app restore the panel itself)
4. `pm grant dev.kj5.glassvolume android.permission.POST_NOTIFICATIONS`

   — 2–4 come **after** the install, since a replaced app loses its appops.

5. `am start-foreground-service -n dev.kj5.glassvolume/.HudService`
6. `settings put system disable_volume_dialog 1`, but **only** once
   `dumpsys activity services` shows `HudService` running. Otherwise it opens the app and
   leaves the panel alone: hiding the panel while no pill can be drawn means a volume key
   shows nothing at all.

Pressing it again stops the service and writes `disable_volume_dialog 0`. `uninstall.sh`
does the same and removes the app.

The app writes the same switch itself: `HudService` sets it once it can draw (on start and
on the first attach), and puts the panel back in `onDestroy` or when the pill cannot be
attached — so a key press never ends up with no volume UI at all.

## The pill

`GlassView` is a single custom `View`, drawn with `Canvas` primitives — no drawables, no
layouts, no resources anywhere in the APK. It is a **vertical** capsule, like the iOS panel,
not a horizontal slider:

| Part | How it is drawn |
| --- | --- |
| halo | four rounded rects grown 0.85–3.4 dp, `#17000000 → #0D000000`, so the glass sits on the screen |
| body | rounded rect, vertical gradient `#8AFFFFFF → #4DFFFFFF → #2BFFFFFF`, radius = width/2 |
| liquid sheen | diagonal `#33FFFFFF → transparent` gradient across the upper half |
| rim | 1 dp stroke, vertical gradient `#B8FFFFFF → #59FFFFFF → #1FFFFFFF` |
| track | 6.5 dp vertical groove, `#2BFFFFFF`, plus a shade on its far side so it reads sunken |
| fill | vertical bar growing **from the bottom**, `#FFFFFFFF → #F2F7FCFF → #D9E6F0FF` |
| glow | 16 dp radial `#59FFFFFF → transparent` at the front of the fill |
| front edge | 15 × ~4 dp white bar with rounded caps |
| glyph | speaker path + one arc (above 16 %) + a second arc (above 55 %), crossed out when muted |

Window: `TYPE_APPLICATION_OVERLAY`, `FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL |
FLAG_LAYOUT_IN_SCREEN`, capsule 56 × 190 dp by default plus 7 dp of halo room, at the screen
edge the volume keys sit on (`RIGHT | CENTER_VERTICAL` by default, a setting flips it to the
left) and vertically centred. While hidden it is `INVISIBLE` **and** `FLAG_NOT_TOUCHABLE`, so
it never swallows a touch.

On Android 12+ it also asks for `LayoutParams.setBlurBehindRadius(56)` inside a try/catch: if
the ROM implements window blur you get a real frosted backdrop, otherwise the translucency is
the glass. Nothing breaks either way — and the blur is applied in a second attempt at adding
the window, so a ROM that refuses window blur costs the frosted backdrop, never the pill.
The app's screen prints either result (`Pill window: ...`).

Animation: appears with alpha 0 → configured opacity, scale 0.9 → 1 and a 6 dp slide in from
the edge over 190 ms; hides after a configurable delay (default 2.2 s) by fading to 0.94. The
fill follows the finger with no easing while dragging and springs otherwise. Dragging is
**vertical**: `fraction = (trackBottom − y) / (trackBottom − trackTop)`.

## Following the volume

Three independent sources, so the pill appears even when the ROM drops one of them:

1. `android.media.VOLUME_CHANGED_ACTION` (the broadcast `AudioService` sends on every change,
   from keys, apps or the shade) carrying `EXTRA_VOLUME_STREAM_TYPE` / `..._STREAM_VALUE`.
2. A `ContentObserver` on the `Settings.System` keys `volume_music`, `volume_ring`,
   `volume_notification`, `volume_alarm`, `volume_voice`, `volume_system`,
   `volume_bluetooth_sco`, `volume_accessibility`.
3. A **level poll** every 200 ms while the screen is on (`PowerManager.isInteractive()`),
   reading the six key streams straight from `AudioManager` and comparing them with the values
   it saw last. This is what makes the pill show up when a ROM neither broadcasts nor writes
   the settings synchronously with a key press — nothing has to be delivered to us for the pill
   to appear. It costs a handful of local `getStreamVolume()` calls per tick, and it stops
   while the screen is off.

Our own `setStreamVolume()` would otherwise re-enter all three paths, so it sets a 500 ms
suppression window and refreshes the poller's remembered levels.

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

Not run on the device yet: the APK builds in CI, but the first `am start-foreground-service`
and how the pill looks on the Spark 20's 720 × 1612 panel are still to be checked.

First run on the phone showed two things, both now addressed:

- the pill did not appear when the volume keys were pressed. The broadcast and the settings
  observer alone were not enough, so the 200 ms level poll above was added — it needs nothing
  from the ROM. The app's screen also prints the source of the last trigger
  (`broadcast`, `settings`, `poll` or `preview`), which tells us at a glance which path works.
- it was drawn as a horizontal slider. `GlassView` is now a vertical iOS-style capsule and
  `HudService` places it at the screen edge instead of along the bottom.

Still open: blur availability (cosmetic) and whether the auto-start path for
`am start-foreground-service` on a freshly installed package is accepted (the script falls
back to opening the app).

Round two on the phone — the pill still did not show on a key press, so three things that
can each swallow it silently were closed:

- **the APK on the phone may have been the old one.** CI builds are signed with a fresh
  debug key on every run, so `pm install -r` refuses to install over the previous build; the
  Action script's "only when the APK is newer" stamp then never replaced it either. Action
  now always installs and falls back to uninstall + install, and the appops are granted
  after the install.
- **the frosted backdrop sat in the critical path.** `setBlurBehindRadius()` and
  `FLAG_BLUR_BEHIND` were set on the same `LayoutParams` that were then added, inside the
  same `try` — a ROM that refuses window blur for an overlay window made `addView()` throw,
  and the pill was never there. The window is now added first and retried without blur if
  the ROM refuses it.
- **the panel was hidden even when the pill could not be drawn**, which is what "the volume
  keys do nothing" looks like. The panel is now hidden only while the service runs and can
  draw, and `HudService` puts it back itself in `onDestroy`, or as soon as `attach()` fails.

The app's screen now prints both the last trigger (`broadcast`, `settings`, `poll` or
`preview`) and the window result: `Pill window: none` means the window went on the screen,
anything else is the reason it was refused.
