package com.limelight.cwt;

import android.annotation.TargetApi;
import android.app.Activity;
import android.os.Build;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

/**
 * Handles the back gesture on Android 13 or later, where onBackPressed() isn't called for activities
 * with enableOnBackInvokedCallback. It's separate so that older versions never load these classes.
 */
@TargetApi(Build.VERSION_CODES.TIRAMISU)
final class CwtBackCallback {
    private final OnBackInvokedDispatcher dispatcher;
    private final OnBackInvokedCallback callback;

    private CwtBackCallback(Activity activity, Runnable onBack) {
        dispatcher = activity.getOnBackInvokedDispatcher();
        callback = onBack::run;
        dispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback);
    }

    /** Returns null on versions that call onBackPressed() instead. */
    static CwtBackCallback register(Activity activity, Runnable onBack) {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ? new CwtBackCallback(activity, onBack) : null;
    }

    void unregister() {
        dispatcher.unregisterOnBackInvokedCallback(callback);
    }
}
