#!/system/bin/sh
# KernelSU / Magisk "Action" button.
#
# Press once  -> installs the HUD app (if missing or newer), grants what it needs,
#                hides the HiOS volume panel and starts the pill.
# Press again -> stops the pill and restores the HiOS panel.
#
# Nothing here needs a reboot, which is what makes it usable on temporary root.

MODDIR=${0%/*}
APK=$MODDIR/app/GlassVolume.apk
STAMP=$MODDIR/.installed
PKG=dev.kj5.glassvolume
ACT=$PKG/.MainActivity
SVC=$PKG/.HudService
MARK=$MODDIR/on

say() { echo "$*"; }

say "== KJ5 Glass Volume =="

if [ ! -f "$APK" ]; then
    say "ERROR: app/GlassVolume.apk is missing from the module."
    say "Use the zip built by CI (it packs the APK); a source checkout has no APK."
    exit 1
fi

# ---------------------------------------------------------------- install / update
if [ ! -f "$STAMP" ] || [ "$APK" -nt "$STAMP" ]; then
    say "installing the HUD app..."
    if pm install -r -g "$APK" >/dev/null 2>&1; then
        touch "$STAMP"
    elif pm install -r "$APK" >/dev/null 2>&1; then
        touch "$STAMP"
    else
        say "install failed - is the package still installed as a system app?"
    fi
else
    say "HUD app already installed"
fi

# ---------------------------------------------------------------- permissions
appops set $PKG SYSTEM_ALERT_WINDOW allow >/dev/null 2>&1
appops set $PKG WRITE_SETTINGS allow >/dev/null 2>&1
pm grant $PKG android.permission.POST_NOTIFICATIONS >/dev/null 2>&1

# ---------------------------------------------------------------- toggle
if [ -f "$MARK" ]; then
    rm -f "$MARK"
    am stop-service -n $SVC >/dev/null 2>&1 || am force-stop $PKG >/dev/null 2>&1
    settings put system disable_volume_dialog 0
    say "OFF - pill stopped, HiOS volume panel restored"
    exit 0
fi

touch "$MARK"
settings put system disable_volume_dialog 1

if am start-foreground-service -n $SVC >/dev/null 2>&1 \
        && dumpsys activity services $PKG 2>/dev/null | grep -q HudService; then
    say "ON  - liquid-glass pill running, HiOS panel hidden"
else
    am start -n $ACT >/dev/null 2>&1
    say "ON  - opened the app; grant \"display over other apps\" if it asks, then Start"
fi

say "press Action again to go back to the HiOS panel"
