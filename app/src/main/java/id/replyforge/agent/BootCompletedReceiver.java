package id.replyforge.agent;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

public class BootCompletedReceiver extends BroadcastReceiver {

    private static final String TAG = "ReplyForgeBoot";

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent == null ? null : intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action)
                && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            return;
        }
        try {
            if (!ReplyForgeDb.getInstance(context).isOnboardingCompleted()) {
                return;
            }
            if (!ChannelConnectionDetector.isPostNotificationsGranted(context)) {
                Log.w(TAG, "Skipping auto-start on boot: POST_NOTIFICATIONS not granted");
                return;
            }
            ReplyForgeForegroundService.start(context);
            Log.i(TAG, "Foreground service start requested after " + action);
        } catch (Exception e) {
            Log.w(TAG, "Could not start foreground service after " + action, e);
        }
    }
}
