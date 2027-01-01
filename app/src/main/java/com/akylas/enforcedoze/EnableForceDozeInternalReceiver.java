package com.akylas.enforcedoze;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Non-exported entry point for EnforceDoze's own "enable" notification action, so it keeps
 * working while external control is disabled.
 */
public class EnableForceDozeInternalReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        EnableForceDozeService.enable(context);
    }
}
