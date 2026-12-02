# KJ5 Volume Hooks (LSPosed)

Runtime hooks for the HiOS volume panel and the framework volume table on the TECNO
Spark 20 (KJ5 / MT6768 / HiOS 13).

Two things it can do today:

1. **Force big volume** — replaces
   `com.transsion.systemui.volume.TrVolumeDialogImpl.isBigVolumeOn()` with `true`, so the
   slider gets the two extra steps at the top without touching any prop.
2. **Widen the step table (off by default)** — replaces every non-zero entry of
   `com.android.server.audio.AudioService.MAX_STREAM_VOLUME` (stock
   `{15,15,15,15,15,15,15,15,15,15,15,15}`) with `VOLUME_STEPS`, e.g. `30` for twice as
   many steps. The audio policy works on a 0–100 index scale, so 30 is well within range.

It also logs which panel views exist (`mDialog`, `mDialogRowsView`, `mExtendView`,
`mMuteTimeContainer`, `mRingerDrawerContainer`) — that log is what the next hooks
(mute timer, ringer drawer, row layout) should be written against.

## Scope

In LSPosed, enable the module for:

- `com.android.systemui` — the panel (`TrVolumeDialogImpl` lives in TranSystemUI)
- `android` — `system_server`, for the `AudioService` step table

## Build

CI: [`.github/workflows/build.yml`](../../.github/workflows/build.yml) runs
`gradle -p xposed/kj5-volume-hooks assembleDebug` and uploads `app-debug.apk`.

Locally, with a JDK 17 and the Android SDK:

```bash
cd xposed/kj5-volume-hooks
gradle assembleDebug        # or open the folder in Android Studio
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The module has no launcher icon by design — LSPosed lists it under Modules.

## Where the code points

| Hook | File / reason |
| --- | --- |
| `TrVolumeDialogImpl#isBigVolumeOn()` | static, `persist.audio.bigvolume.enabled` + `.switch` + `TsFeatureOption.IS_BIG_VOLUME_SUPPORT` |
| `TrVolumeDialogImpl` rows | `R.layout.tr_volume_dialog_row`, `VolumeRow.levelMax`, `slider.setMax(...)`, exceed-mode flags |
| `TrVolumeDialogImpl` extras | `TrExtensionVolumeView`, `MuteTimeAdapter` (`tr_extension_volume_mute_item`), ringer drawer |
| `AudioService.MAX_STREAM_VOLUME` | `protected static int[]`, assigned in the class initialiser |

When `VOLUME_STEPS` is used, check afterwards with:

```bash
adb shell dumpsys audio | grep -i -A2 'stream volume'
```
