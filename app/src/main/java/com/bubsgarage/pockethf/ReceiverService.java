package com.bubsgarage.pockethf;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

/** Keeps the receiver running with the screen off (foreground service, microphone type). */
public class ReceiverService extends Service {
    private static final String CHANNEL = "receiver";
    private static final int NOTIFY_ID = 1;
    private PowerManager.WakeLock wakeLock;

    public static void start(Context ctx) {
        ctx.startForegroundService(new Intent(ctx, ReceiverService.class));
    }

    public static void stop(Context ctx) {
        ctx.stopService(new Intent(ctx, ReceiverService.class));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Receiver", NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_hf)
                .setContentTitle("PocketHF")
                .setContentText("Listening for " + Receiver.get().label())
                .setContentIntent(open)
                .setOngoing(true)
                .build();
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                startForeground(NOTIFY_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
            } catch (Exception e) {
                Receiver.get().stop();
                stopSelf();
                return START_NOT_STICKY;
            }
        } else {
            startForeground(NOTIFY_ID, n);
        }
        if (wakeLock == null) {
            PowerManager pm = getSystemService(PowerManager.class);
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PocketHF:receiver");
            wakeLock.acquire();
        }
        Receiver.get().start(this);
        return START_NOT_STICKY;
    }

    /** Swiped away from recent apps: let go of the Bluetooth radio, unless the user wants it kept. */
    @Override
    public void onTaskRemoved(Intent rootIntent) {
        boolean keep = getSharedPreferences(MainActivity.PREFS, MODE_PRIVATE).getBoolean(MainActivity.KEY_BT_KEEP, false);
        if (BtRadio.selected(this) && !keep) {
            TxEngine.get().halt();
            stopSelf();
        }
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public void onDestroy() {
        Receiver.get().stop();
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        wakeLock = null;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
