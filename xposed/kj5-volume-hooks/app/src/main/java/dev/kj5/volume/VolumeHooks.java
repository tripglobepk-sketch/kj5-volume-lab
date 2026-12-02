package dev.kj5.volume;

import java.util.Arrays;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XC_MethodReplacement;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * Hooks for the TECNO Spark 20 (KJ5, MT6768, HiOS 13 / Android 13) volume path.
 *
 * Everything here was derived from the stock firmware, see:
 *   docs/volume-ui.md      panel = com.transsion.systemui.volume.TrVolumeDialogImpl
 *   docs/volume-stack.md   steps = AudioService.MAX_STREAM_VOLUME (15 for every stream)
 *
 * Scope the module to com.android.systemui and android in LSPosed; the panel runs in the
 * first, AudioService in the second (system_server).
 */
public class VolumeHooks implements IXposedHookLoadPackage {

    private static final String TAG = "[kj5-volume] ";

    private static final String PKG_SYSTEMUI = "com.android.systemui";
    private static final String PKG_ANDROID = "android";

    private static final String CLS_TR_DIALOG =
            "com.transsion.systemui.volume.TrVolumeDialogImpl";
    private static final String CLS_AUDIO_SERVICE = "com.android.server.audio.AudioService";

    /** Force TrVolumeDialogImpl#isBigVolumeOn() to true. */
    private static final boolean FORCE_BIG_VOLUME = true;

    /**
     * New value for every entry of AudioService.MAX_STREAM_VOLUME (stock: 15 = 16 steps).
     * 0 keeps the stock table. 30 doubles the granularity; the audio policy already works
     * on a 0..100 index scale, so anything up to 100 is representable.
     */
    private static final int VOLUME_STEPS = 0;

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (PKG_SYSTEMUI.equals(lpparam.packageName)) {
            hookVolumeDialog(lpparam.classLoader);
        } else if (PKG_ANDROID.equals(lpparam.packageName)) {
            hookAudioService(lpparam.classLoader);
        }
    }

    private void hookVolumeDialog(ClassLoader cl) {
        if (FORCE_BIG_VOLUME) {
            try {
                XposedHelpers.findAndHookMethod(CLS_TR_DIALOG, cl, "isBigVolumeOn",
                        XC_MethodReplacement.returnConstant(Boolean.TRUE));
                XposedBridge.log(TAG + "isBigVolumeOn() forced on");
            } catch (Throwable t) {
                XposedBridge.log(TAG + "isBigVolumeOn hook failed: " + t);
            }
        }
        logDialogFacts(cl);
    }

    /**
     * Log which of the panel's private views exist, so the next round of hooks (mute timer,
     * ringer drawer, row layout) can be written against real objects instead of guesses.
     */
    private void logDialogFacts(ClassLoader cl) {
        String[] names = {
                "mDialog", "mDialogView", "mDialogRowsView", "mDialogRowsViewContainer",
                "mExtendView", "mMuteTimeContainer", "mRingerDrawerContainer"
        };
        try {
            Class<?> dialog = XposedHelpers.findClass(CLS_TR_DIALOG, cl);
            StringBuilder sb = new StringBuilder(TAG).append("panel fields:");
            for (String name : names) {
                boolean present;
                try {
                    XposedHelpers.findField(dialog, name);
                    present = true;
                } catch (Throwable missing) {
                    present = false;
                }
                sb.append(' ').append(name).append(present ? "=present" : "=absent");
            }
            XposedBridge.log(sb.toString());
        } catch (Throwable t) {
            XposedBridge.log(TAG + "panel introspection failed: " + t);
        }
    }

    private void hookAudioService(ClassLoader cl) {
        if (VOLUME_STEPS <= 0) {
            XposedBridge.log(TAG + "AudioService: step table left stock");
            return;
        }
        try {
            final Class<?> audioService = XposedHelpers.findClass(CLS_AUDIO_SERVICE, cl);
            XposedBridge.hookAllConstructors(audioService, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        int[] stock = (int[]) XposedHelpers.getStaticObjectField(
                                audioService, "MAX_STREAM_VOLUME");
                        if (stock == null) {
                            return;
                        }
                        int[] tuned = Arrays.copyOf(stock, stock.length);
                        for (int i = 0; i < tuned.length; i++) {
                            if (tuned[i] == 0) {
                                continue; // stream disabled in this build
                            }
                            tuned[i] = VOLUME_STEPS;
                        }
                        XposedHelpers.setStaticObjectField(audioService,
                                "MAX_STREAM_VOLUME", tuned);
                        XposedBridge.log(TAG + "MAX_STREAM_VOLUME "
                                + Arrays.toString(stock) + " -> " + Arrays.toString(tuned));
                    } catch (Throwable t) {
                        XposedBridge.log(TAG + "MAX_STREAM_VOLUME patch failed: " + t);
                    }
                }
            });
        } catch (Throwable t) {
            XposedBridge.log(TAG + "AudioService hook failed: " + t);
        }
    }
}
