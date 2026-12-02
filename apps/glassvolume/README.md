# Glass Volume (app)

The volume pill itself: a translucent, blurred-looking slab with a frosted track, a glowing
knob and a soft specular sheen — iOS-style, drawn entirely with `Canvas` primitives.

- **No resources at all.** No layouts, drawables, themes or strings; the UI is built in code.
  Nothing can fail to inflate on a themed HiOS build.
- **No dependencies.** Plain Java against the framework, `minSdk 29`, `targetSdk 33`.
- **One file per concern:** `HudService` (window + volume tracking), `GlassView` (drawing and
  dragging), `MainActivity` (settings), `Prefs`, `BootReceiver`.

## How it follows the volume

1. `android.media.VOLUME_CHANGED_ACTION` broadcast (hardware keys, apps, notification shade).
2. A `ContentObserver` on `Settings.System` keys `volume_music`, `volume_ring`,
   `volume_notification`, `volume_alarm`, `volume_voice`, `volume_system`,
   `volume_bluetooth_sco`, `volume_accessibility` as a fallback.

Dragging the pill calls `AudioManager.setStreamVolume()`; the resulting broadcast echo is
suppressed for 450 ms so the pill does not fight the finger.

## The window

```java
TYPE_APPLICATION_OVERLAY, FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL
| FLAG_LAYOUT_IN_SCREEN | FLAG_NOT_TOUCHABLE   // touchable only while visible
Gravity.BOTTOM | CENTER_HORIZONTAL, y = bottom offset (default 110 dp)
```

While hidden the pill is `INVISIBLE` **and** `FLAG_NOT_TOUCHABLE`, so it never eats touches.
On Android 12+ it asks for `setBlurBehindRadius(48)` inside a try/catch — if the ROM supports
window blur you get a real frosted backdrop, otherwise the translucency stands in for it.

## Build

```bash
cd apps/glassvolume
gradle assembleDebug          # -> app/build/outputs/apk/debug/app-debug.apk
```

CI builds it and packs it into the KernelSU module — see
[`.github/workflows/build.yml`](../../.github/workflows/build.yml).
