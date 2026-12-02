# The volume panel (HiOS)

AOSP's SystemUI is replaced wholesale by Transsion's build:

```
/system_ext/priv-app/TranSystemUI/TranSystemUI.apk     38,329,249 B
  package com.android.systemui, versionName 13.0.5.063, minSdk 33 targetSdk 33
  classes.dex 10.9 MB + classes2.dex 1.7 MB
  resources.arsc 20.2 MB, 4,514 binary XML resources — names are obfuscated
```

The dialog itself is **not** AOSP's `VolumeDialogImpl`; it is
`com.transsion.systemui.volume.TrVolumeDialogImpl`, still driven by the AOSP plumbing that
is also in the APK (`VolumeDialogComponent`, `VolumeDialogControllerImpl`,
`plugins.VolumeDialog`, `plugins.VolumeDialogController`). AOSP's own
`com.android.systemui.volume.VolumeDialogImpl` is still present, unused.

## The window

From the decompiled constructor:

```java
window.setType(2020);                                  // TYPE_VOLUME_OVERLAY
attributes.gravity = res.getInteger(R.integer.volume_dialog_gravity);
dialog.setContentView(R.layout.tr_volume_dialog);
mDialogView  = dialog.findViewById(R.id.volume_dialog);
mDialogView.setAlpha(0.0f);
((MarginLayoutParams) mDialogView.getLayoutParams())
        .topMargin = res.getDimensionPixelOffset(R.dimen.volume_dialog_top_margin);
```

- Content layout: **`tr_volume_dialog`**; one row per stream is inflated from
  **`tr_volume_dialog_row`**; the mute-time list item from
  **`tr_extension_volume_mute_item`**.
- `BackgroundBlurDrawable` for the translucent panel, `InteractionJankMonitor` for jank
  metrics, corner radius and width from `R.dimen`/`R.integer`, fade + scale animations
  (`mDialogShowAnimationDurationMs` / `mDialogHideAnimationDurationMs`).

## What HiOS adds on top of AOSP

Fields on `TrVolumeDialogImpl` show the feature set:

| Feature | Evidence |
| --- | --- |
| **Mute timer** — a countdown that un-mutes ring/notification | `mMuteTime`, `mMuteTimeCountdownAnim`, `mMuteTimeProgress` (`TrRingerProgress`), `mMuteTimeList` (`RecyclerView` + `MuteTimeAdapter`), `mMuteTimeToast` (`TrCustomToast`), `Settings.Global "mute_item_checked_time"` |
| **Ringer drawer** — normal / vibrate / mute with animated icons | `mRingerDrawerContainer`, `mRingerDrawerNormal/Vibrate/Mute`, `mRingerAnimator`, `mRingerCount`, `Settings.Secure "manual_ringer_toggle_count"` |
| **Animated (APNG) media/notification icons** | `mMediaOnAnim`, `mMediaOffAnim`, `mNotificationOnAnim`, `mNotificationOffAnim` + `assets/ts_qc_volume_music_off.png`, `assets/volume_change/volume_up_1..3.png`, `volume_down_1..3.png` |
| **Accessibility captions (ODI)** | `mODICaptionsIcon` (`CaptionsToggleImageButton`), `mODICaptionsTooltipViewStub` |
| **Extra panel ("extension view")** | `mExtendView` (`TrExtensionVolumeView`), `mExtensionFadeAnim` |
| **Bike mode hook** | `Settings.Global "bike_mode_enabled"` |
| **Themed icon tint** | `res/color/tr_volume_icon_tint.xml` + `res/color-night-v8/tr_volume_icon_tint.xml` |
| **Big volume (hidden)** | see below |

## Big volume — two steps above max

```java
public static boolean isBigVolumeOn() {
    return (TRAN_BIG_VOLUME_SUPPORT
            && "true".equals(SystemProperties.get("persist.audio.bigvolume.switch", "false")))
        || TsFeatureOption.IS_BIG_VOLUME_SUPPORT;
}

// TRAN_BIG_VOLUME_SUPPORT is resolved once, at class load:
static final boolean TRAN_BIG_VOLUME_SUPPORT =
        "true".equals(SystemProperties.get("persist.audio.bigvolume.enabled", "false"));
```

When it is on, the row's slider is extended and the dialog switches in and out of "exceed
mode" (`mShowEnterExceedMode` / `mShowExitExceedMode`), and the boundary callback accepts
`level == levelMax + 2`:

```java
boolean z = isBigVolumeOn() && streamState.level == streamState.levelMax + 2;
if (i3 == streamState.levelMax || z) { /* boundary/vibrate feedback */ }
...
if (isBigVolumeOn() && i9 > volumeRow.ss.levelMax && !mShowEnterExceedMode) { ... }
```

So: two extra steps above the declared maximum, with their own animation and icon state.
Both props default to `false`, and `TsFeatureOption.IS_BIG_VOLUME_SUPPORT` is a build-time
flag — on this build the feature is off unless a prop is set.

## Resource obfuscation

TranSystemUI's resource **names** are rewritten (`res/-xA.xml`, `res/VoL.xml`,
`res/0WM.xml`, …) the way AndResGuard does it, but the resources themselves are intact:
the AXML still carries real tag names and ids, e.g.

```xml
<com.transsion.systemui.widget.TrBrightnessSliderView ...>
  <com.transsion.systemui.widget.QcToggleSeekBar android:id="@7F0B070F" ... />
```

Consequences for modules:

- An **RRO overlay cannot target TranSystemUI** — overlay items need the resource name,
  and every name is obfuscated per build. Same for `apktool`-style patches: they work, but
  they are pinned to one SystemUI build.
- **Code hooks are stable**: the class/method names are plain
  (`TrVolumeDialogImpl`, `isBigVolumeOn`, `mDialogRowsView`, …) and survive obfuscation of
  resources.

## Hook points (LSPosed)

| Target | Why |
| --- | --- |
| `com.transsion.systemui.volume.TrVolumeDialogImpl#isBigVolumeOn()` | force the hidden mode without props |
| `TrVolumeDialogImpl#updateVolumeRowSliderH` / row updates (`VolumeRow.levelMax`, `slider.setMax`) | change how many steps the slider offers |
| `TrVolumeDialogImpl` fields `mDialog`, `mDialogView`, `mDialogRowsView`, `mMuteTime*`, `mRingerDrawer*` | restyle / remove the mute timer or ringer drawer |
| `com.android.server.audio.AudioService` static `MAX_STREAM_VOLUME` (`int[12]`, all `15`) | finer or coarser steps system-wide (15 → 30) |
| `AudioService#getStreamMaxVolume` / `#adjustStreamVolume` | clamp, re-map or bypass the safe-volume path |
| `VolumeDialogControllerImpl` | inject arbitrary rows, reorder, hide a stream |

The panel runs in the **systemui** process (`com.android.systemui`), so the Xposed module
must be scoped to `com.android.systemui`; `AudioService` hooks live in **android**
(`system_server`).
