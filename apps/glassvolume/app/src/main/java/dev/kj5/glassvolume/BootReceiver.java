package dev.kj5.glassvolume;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Brings the HUD back after a reboot or after the module reinstalls the app. */
public class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) {
            return;
        }
        String action = intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action)
                && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            return;
        }
        try {
            Intent service = new Intent(context, HudService.class);
            context.startForegroundService(service);
        } catch (Throwable ignored) {
            // the user can always open the app and press Start
        }
    }
}
