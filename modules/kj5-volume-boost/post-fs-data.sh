#!/system/bin/sh
# KJ5 Volume Boost - post-fs-data stage.
#
# props are normally applied by Magisk from system.prop; set them again here so the
# module still works when the user edits system.prop without reinstalling, and so we
# can log what actually landed.

MODDIR=${0%/*}
LOG=$MODDIR/boost.log

if ! command -v resetprop >/dev/null 2>&1; then
    echo "resetprop not found - not running under Magisk?" > "$LOG"
    exit 0
fi

resetprop -n persist.audio.bigvolume.enabled true
resetprop -n persist.audio.bigvolume.switch true

{
    echo "bigvolume.enabled=$(getprop persist.audio.bigvolume.enabled)"
    echo "bigvolume.switch=$(getprop persist.audio.bigvolume.switch)"
    echo "ui=$(getprop ro.build.version.incremental)"
} > "$LOG" 2>&1

exit 0
