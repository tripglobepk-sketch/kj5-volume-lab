#!/system/bin/sh
# KernelSU / Magisk "Action" button.
#
# Press once  -> installs the HUD app, grants what it needs, starts the pill and only
#                then hides the HiOS panel.
# Press again -> stops the pill and restores the HiOS panel.
#
# Nothing here needs a reboot, which is what makes it usable on temporary root.

MODDIR=${0%/*}
APK=$MODDIR/app/GlassVolume.apk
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

# ---------------------------------------------------------------- toggle off
if [ -f "$MARK" ]; then
    rm -f "$MARK"
    am stop-service -n $SVC >/dev/null 2>&1 || am force-stop $PKG >/dev/null 2>&1
    settings put system disable_volume_dialog 0
    say "OFF - pill stopped, HiOS volume panel restored"
    exit 0
fi

# ---------------------------------------------------------------- install / update
# Always install, never "only when newer": CI signs every debug build with a fresh key,
# so installing over the previous build is refused and the phone would keep the APK from
# the previous flash - a pill that never appears while the panel stays hidden.
say "installing the HUD app..."
if ! pm install -r -g "$APK" >/dev/null 2>&1; then
    say "in-place install refused (signing key changed) - replacing the app"
    pm uninstall $PKG >/dev/null 2>&1
    pm install -g "$APK" >/dev/null 2>&1
fi

if pm list packages $PKG 2>/dev/null | grep -q "package:$PKG"; then
    say "HUD app installed"
else
    say "ERROR: the install failed - is the package installed as a system app?"
    settings put system disable_volume_dialog 0
    exit 1
fi

# ---------------------------------------------------------------- permissions
# After the install, never before: a replaced app loses its appops.
appops set $PKG SYSTEM_ALERT_WINDOW allow >/dev/null 2>&1
appops set $PKG WRITE_SETTINGS allow >/dev/null 2>&1
pm grant $PKG android.permission.POST_NOTIFICATIONS >/dev/null 2>&1

# ---------------------------------------------------------------- start the pill
touch "$MARK"
am start-foreground-service -n $SVC >/dev/null 2>&1

if ! dumpsys activity services $PKG 2>/dev/null | grep -q HudService; then
    say "the service did not start - opening the app, press Start there"
    am start -n $ACT >/dev/null 2>&1
    # Leave the HiOS panel alone until the pill really runs: with the panel hidden and
    # no pill a volume key would show nothing at all.
    settings put system disable_volume_dialog 0
    say "ON  - app opened; the panel stays until the pill is running"
    exit 0
fi

# Hide the HiOS panel only once the pill is up. The app writes the same switch while it
# runs and puts the panel back when it stops.
settings put system disable_volume_dialog 1
say "ON  - liquid-glass pill running, HiOS panel hidden"
say "press Action again to go back to the HiOS panel"
