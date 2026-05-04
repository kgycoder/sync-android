package com.sync.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class MediaActionReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        if (action == null) return;
        // Forward to the running MainActivity via broadcast
        Intent forward = new Intent("com.sync.app.MEDIA_ACTION");
        forward.setPackage(context.getPackageName());
        switch (action) {
            case SyncBackendService.ACTION_PREV:
                forward.putExtra("command", "mediaPrev");
                break;
            case SyncBackendService.ACTION_PLAY_PAUSE:
                forward.putExtra("command", "mediaPlayPause");
                break;
            case SyncBackendService.ACTION_NEXT:
                forward.putExtra("command", "mediaNext");
                break;
            default:
                return;
        }
        context.sendBroadcast(forward);
    }
}
