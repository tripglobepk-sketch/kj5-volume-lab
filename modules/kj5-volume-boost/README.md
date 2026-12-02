# KJ5 Volume Boost (Magisk, v0.1)

Props-only module. It makes HiOS' hidden **big volume** mode available: after installing,
the volume panel's slider goes two steps past the normal maximum (16 steps → 18 on this
build), and `AudioService` accepts levels above the reported max, which the MTK HAL maps
onto extra gain steps.

Nothing is replaced, so it cannot break boot and it survives a firmware update.

## Install

Magisk / KernelSU / APatch:

1. Zip the *contents* of this folder (so `module.prop` sits at the zip root):
   `cd modules/kj5-volume-boost && zip -r ../kj5_volume_boost.zip .`
2. Install that zip in the Magisk app, reboot.
3. Raise the volume: the slider should now go past the last normal step (the panel plays
   the exceed animations `volume_up_3` / `volume_down_3`).

`boost.log` next to `module.prop` (i.e. `/data/adb/modules/kj5_volume_boost/boost.log`)
shows what the props ended up as after boot.

## What it sets

```
persist.audio.bigvolume.enabled=true
persist.audio.bigvolume.switch=true
```

Read by `com.transsion.systemui.volume.TrVolumeDialogImpl` (in
`/system_ext/priv-app/TranSystemUI`), see [../../docs/volume-ui.md](../../docs/volume-ui.md).

## Remove

Delete the module in Magisk and reboot (or `touch /data/adb/modules/kj5_volume_boost/disable`
and reboot — the props then stay at their defaults).

## Next step for this module

Finer control than "on/off" needs the loudness curve, which lives in
`/vendor/etc/audio_policy_volumes.xml` (millibels per 0–100 index, per stream × device
category, see [../../docs/volume-stack.md](../../docs/volume-stack.md)). The plan is to
ship a regenerated `system/vendor/etc/audio_policy_volumes.xml` in this module with:

- MUSIC/speaker flattened at the bottom: `1:-40 20:-26 60:-12 100:0` instead of
  `1:-58 20:-40 60:-17 100:0`, so the first steps are usable indoors;
- RING/NOTIFICATION speaker kept as is (they are already `-29.7 dB` at step 1);
- optionally a `-2 dB` trim at index 100 for the headset category if the extra big-volume
  steps clip.

That file must be generated per firmware build (the file is 12.7 kB and every `_a`/`_b`
slot build can differ), so it is deliberately not in v0.1.
