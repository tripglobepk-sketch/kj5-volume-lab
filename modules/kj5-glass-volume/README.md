# KJ5 Glass Volume — KernelSU module

Replaces the HiOS volume panel on the TECNO Spark 20 (KJ5) with an iOS-style, liquid-glass
volume pill you can drag.

```
module.prop          module metadata
action.sh            the Action button (install + toggle, live, no reboot)
service.sh           re-hides the HiOS panel at boot (persistent-root builds only)
uninstall.sh         stops the pill, uninstalls the app, restores the HiOS panel
app/GlassVolume.apk  the HUD app — put here by CI
```

## Install

1. Flash `KJ5_GlassVolume_ksu.zip` (built by CI, with the APK inside) in **KernelSU**.
2. Open the module and press **Action**.
3. That is it: the HiOS panel is switched off and the pill appears when you press the
   volume keys. Drag the pill to change the volume.

Press **Action** again to go back to the HiOS panel. Removing the module restores everything.

## Why this works without a reboot (temporary root)

Two pieces of state do the work, and neither lives in a boot script:

- `settings put system disable_volume_dialog 1` — SystemUI's `VolumeDialogControllerImpl`
  reads it at startup **and watches it with a ContentObserver**, so the HiOS panel stops
  showing the moment it is written (`docs/glass-volume-ui.md` has the decompiled lines).
- the HUD app in `/data` — a normal installed app, so it keeps working after a reboot even
  when root is gone. Its boot receiver brings the pill back.

## What Action does, in order

```
pm install -r -g app/GlassVolume.apk        (skipped when the APK is not newer)
appops set dev.kj5.glassvolume SYSTEM_ALERT_WINDOW allow
appops set dev.kj5.glassvolume WRITE_SETTINGS allow
pm grant dev.kj5.glassvolume POST_NOTIFICATIONS
settings put system disable_volume_dialog 1
am start-foreground-service -n dev.kj5.glassvolume/.HudService
```

If the service refuses to start it opens the app instead, where **Start** does the same.

## Safety net

If anything goes wrong you still have volume — the keys keep working, only the *panel* is
hidden. Press Action again (or `settings put system disable_volume_dialog 0` in a root
shell) and HiOS is back.

If a key press shows nothing at all, look at the HUD app's notification: it changes to
"Grant \"display over other apps\" to show the pill" when the key press reached the app but the
floating-window permission is missing. Otherwise open **Glass Volume** and read
*Last volume trigger* — it names the source that produced the pill (`broadcast`, `settings`,
`poll` or `preview`), which tells us which path this ROM actually uses.

## Settings

Open **Glass Volume** in the app drawer: floating-window permission, which side the pill sits
on (right by default — the side of the volume keys), width and height of the capsule, distance
from the edge, vertical offset, auto-hide delay, opacity, haptics and an optional backdrop
blur (Android 12+; only takes effect if the ROM implements window blur). The screen also shows
the source of the last volume trigger (`broadcast`, `settings`, `poll`), which is how we tell
whether the ROM needs the polling path.
