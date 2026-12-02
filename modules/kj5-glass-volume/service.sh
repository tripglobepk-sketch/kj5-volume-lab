#!/system/bin/sh
# Only runs when root is persistent across boots (KernelSU with permanent root).
# With temporary root the module scripts never run, but nothing is lost: the HUD app
# lives in /data and Settings.System disable_volume_dialog=1 survives the reboot too.

MODDIR=${0%/*}

[ -f "$MODDIR/on" ] || exit 0

settings put system disable_volume_dialog 1
