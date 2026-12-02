# How volume works on KJ5 (Android 13 / HiOS 13)

Six layers, from the button to the speaker.

## 1. Keys

`framework` → `PhoneWindowManager.interceptKeyBeforeDispatching` handles
`KEYCODE_VOLUME_UP/DOWN` unless `config_handleVolumeKeysInWindowManager` says otherwise,
and calls `AudioService.adjustSuggestedStreamVolume(...)` — music for up/down (long-press
= fast ramp), ring when the phone is ringing, and `adjustVolume` for other contexts.

## 2. AudioService — where the step count lives

`/system/framework/services.jar` → `com.android.server.audio.AudioService`.
Transsion's build is modified right here:

```java
MAX_STREAM_VOLUME = new int[]{15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15, 15};
MIN_STREAM_VOLUME = new int[]{ 1,  0,  0,  0,  1,  0,  0,  0,  0,  0,  1,  0};
```

AOSP ships `{5,7,7,15,7,7,15,7,15,15,15,15}` for the same array, so on this phone
**every** stream (voice call, system, ring, music, alarm, notification, BT SCO, DTMF, TTS,
accessibility, assistant) has 16 positions 0…15 instead of a mix of 6/8/16.

Order of the arrays: `0 VOICE_CALL, 1 SYSTEM, 2 RING, 3 MUSIC, 4 ALARM,
5 NOTIFICATION, 6 BLUETOOTH_SCO, 7 SYSTEM_ENFORCED, 8 DTMF, 9 TTS, 10 ACCESSIBILITY,
11 ASSISTANT`.

`MIN_STREAM_VOLUME` = `1` for voice call, alarm and accessibility means those streams can
never be muted to 0 through the UI (they can go to 1, i.e. −42 dB or so), the rest can hit 0.

Also in `services.jar`:

- **Safe volume** (EU/AU hearing protection): driven by framework bools
  `config_safe_media_volume_enabled` and `config_safe_media_disable_on_volume_up`
  (both present in `framework-res.apk`). When armed, raising music past the threshold pops
  the "high volume" dialog and forces a press-to-confirm.
- **Absolute volume** prescale: `config_prescaleAbsoluteVolume_index1/2/3` — the three
  points where A2DP absolute volume is rescaled for this device.
- Stream aliasing (AOSP defaults): ring/notification/system/enforced/dtmf follow the same
  volume unless the user splits them, so a module that changes one usually changes the group.

## 3. Audio policy

`/vendor/etc/audio_policy_configuration.xml` (19.5 kB) declares the HAL modules, output
profiles and device ports, and pulls in the two tables:

```xml
<xi:include href="audio_policy_volumes.xml"/>          <!-- project curves -->
<xi:include href="default_volume_tables.xml"/>         <!-- named reference curves -->
<xi:include href="a2dp_audio_policy_configuration.xml"/>
...
```

Speaker, earpiece, headset, BT and USB are separate `deviceCategory` values, so "music over
speaker" and "music over headphone" have independent curves.

## 4. The loudness curves — `audio_policy_volumes.xml`

Points are `index,millibel` on a 0–100 index scale; the framework's 0–15 step is rescaled
into that scale, and the policy converts index → dB per device category. The curves that
matter on this phone (from the file itself, 12,678 bytes):

| Stream | Device category | Curve (index:dB) | Source |
| --- | --- | --- | --- |
| MUSIC | speaker | `1:−58, 20:−40, 60:−17, 100:0` | `DEFAULT_DEVICE_CATEGORY_SPEAKER_VOLUME_CURVE` |
| MUSIC | headset / earpiece / ext | `1:−58, 20:−40, 60:−17, 100:0` | `DEFAULT_MEDIA_VOLUME_CURVE` |
| RING | speaker | `1:−29.7, 33:−20.1, 66:−10.2, 100:0` (explicit) | — |
| NOTIFICATION | speaker | `1:−29.7, 33:−20.1, 66:−10.2, 100:0` (explicit) | — |
| ALARM | speaker | `0:−29.7, 33:−20.1, 66:−10.2, 100:0` (explicit) | — |
| VOICE_CALL | speaker / earpiece | `0:−24, 33:−16, 66:−8, 100:0` (explicit) | — |
| VOICE_CALL | headset | `0:−42, 33:−28, 66:−14, 100:0` (explicit) | — |
| SYSTEM | speaker / earpiece | `1:−24, 33:−18, 66:−12, 100:−6` | `DEFAULT_SYSTEM_VOLUME_CURVE` |
| TTS | speaker | flat 0 dB | `FULL_SCALE_VOLUME_CURVE` |

Two consequences worth remembering when writing a module:

- The MUSIC curve is dB-linear-ish from −58 dB at step 1 to 0 dB at 100. Step 1 is
  therefore almost silent and the top steps are loud — that is why the panel feels
  "quiet then suddenly loud". Flattening the bottom (`1:−40, 20:−24`) is the cheapest
  audible improvement.
- `default_volume_tables.xml` (5,133 B) holds the **named references**; `audio_policy_volumes.xml`
  mostly points at them with `ref=`. Retuning a reference changes every stream that uses it
  (e.g. `DEFAULT_MEDIA_VOLUME_CURVE` is shared by music-headset, call-ext-media, BT-SCO-ext
  and more), while retuning the `ref=` line for one stream/device pair changes only that one.

## 5. HAL and hardware

`/vendor/lib64/hw/`:

```
audio.primary.mt6768.so      MTK primary HAL (this is where the codec/amp gain is applied)
audio.primary.default.so     fallback
audio.bluetooth.default.so   A2DP/SCO
audio.usb.default.so, audio.r_submix.*, audio_policy.stub.so
android.hardware.audio@6.0-impl-mediatek.so / @7.0-impl-mediatek.so
```

Support files in `/vendor/etc/`: `audio_device.xml`, `audio_param/`, `audio_em.xml`,
`audio_effects.xml`, `AudioLog_dynamic.xml`, `audio_policy.conf` (legacy).

The HAL applies the policy's dB value to the MT6768 internal codec / speaker amp; the
"big volume" trick below pushes the index past the declared maximum, which the MTK HAL
maps onto additional gain steps — that is why it can get audibly louder than the slider's
15 positions suggest.

## 6. The panel

See [volume-ui.md](volume-ui.md).

## Quick on-device checks (for whoever has the phone)

```bash
adb shell dumpsys audio | head -80        # per-stream index, max, min, devices
adb shell getprop | grep -i volume        # persist.audio.bigvolume.*
adb shell cmd media_session volume --stream 3 --get
```
