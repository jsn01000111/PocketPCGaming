package com.winlator.pocket.steam;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.IBinder;

import com.winlator.MainActivity;
import com.winlator.R;

/**
 * Keeps the app alive while a Steam game downloads, with a progress notification.
 * Started and stopped by {@link SteamInstallManager}.
 */
public class SteamDownloadService extends Service {
    private static final String CHANNEL_ID = "pocket_steam_downloads";
    private static final int NOTIFICATION_ID = 7451;
    private static final String EXTRA_TITLE = "title";
    private static final String EXTRA_TEXT = "text";
    private static final String EXTRA_PROGRESS = "progress";

    public static void start(Context context, String title, String text, int progress) {
        Intent intent = new Intent(context, SteamDownloadService.class);
        intent.putExtra(EXTRA_TITLE, title);
        intent.putExtra(EXTRA_TEXT, text);
        intent.putExtra(EXTRA_PROGRESS, progress);
        context.startForegroundService(intent);
    }

    /** Updates the notification without restarting the service. */
    public static void update(Context context, String title, String text, int progress) {
        NotificationManager manager = (NotificationManager)context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager != null) manager.notify(NOTIFICATION_ID, build(context, title, text, progress));
    }

    public static void stop(Context context) {
        context.stopService(new Intent(context, SteamDownloadService.class));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String title = intent != null ? intent.getStringExtra(EXTRA_TITLE) : null;
        String text = intent != null ? intent.getStringExtra(EXTRA_TEXT) : null;
        int progress = intent != null ? intent.getIntExtra(EXTRA_PROGRESS, -1) : -1;
        startForeground(NOTIFICATION_ID, build(this, title != null ? title : getString(R.string.ppc_steam), text != null ? text : "", progress));
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        stopForeground(true);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    /** @param progress 0-100, or -1 for an "in progress" bar without a percentage */
    private static Notification build(Context context, String title, String text, int progress) {
        NotificationManager manager = (NotificationManager)context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager != null && manager.getNotificationChannel(CHANNEL_ID) == null) {
            NotificationChannel channel = new NotificationChannel(CHANNEL_ID, context.getString(R.string.ppc_steam_downloads_channel), NotificationManager.IMPORTANCE_LOW);
            channel.setShowBadge(false);
            manager.createNotificationChannel(channel);
        }

        Intent openApp = new Intent(context, MainActivity.class);
        openApp.putExtra("selected_menu_item_id", R.id.menu_item_steam);
        openApp.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pendingIntent = PendingIntent.getActivity(context, 0, openApp, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder builder = new Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ppc_icon_cloud)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false);
        if (progress >= 0) builder.setProgress(100, progress, false);
        else builder.setProgress(0, 0, true);
        return builder.build();
    }
}
