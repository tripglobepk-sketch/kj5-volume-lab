#!/system/bin/sh
# KernelSU runs this when the module is removed: put the phone back the way it was.

PKG=dev.kj5.glassvolume

am force-stop $PKG >/dev/null 2>&1
pm uninstall $PKG >/dev/null 2>&1
settings put system disable_volume_dialog 0

echo "Glass Volume removed, HiOS volume panel restored"
