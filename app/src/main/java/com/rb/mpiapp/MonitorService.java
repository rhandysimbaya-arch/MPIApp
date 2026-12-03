package com.rb.mpiapp;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;

import androidx.core.app.NotificationCompat;

/**
 * Keeps the app checking prices while it is minimised (foreground service with a quiet
 * "monitoring" notification), and rings a clock-style alarm when a price alert fires.
 * The alarm keeps sounding until the user dismisses it.
 */
public class MonitorService extends Service {

    static final String ACT_START = "com.rb.mpiapp.START";
    static final String ACT_STOP = "com.rb.mpiapp.STOP";
    static final String ACT_ALARM = "com.rb.mpiapp.ALARM";
    static final String ACT_STOP_ALARM = "com.rb.mpiapp.STOP_ALARM";
    static final String EXTRA_TITLE = "title", EXTRA_TEXT = "text", EXTRA_STATUS = "status";

    private static final String CH_MONITOR = "monitor";
    private static final String CH_ALARM = "price_alarm";
    private static final int ID_MONITOR = 1, ID_ALARM = 2;

    static MonitorService instance;

    private MediaPlayer player;
    private Vibrator vibrator;
    private PowerManager.WakeLock wakeLock;
    private boolean foreground = false;

    // ------------------------------------------------------------------ helpers for the app

    static void start(Context c, String status) {
        Intent i = new Intent(c, MonitorService.class).setAction(ACT_START).putExtra(EXTRA_STATUS, status);
        try {
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
            else c.startService(i);
        } catch (Exception ignored) {
            // not allowed right now (e.g. app in background); the next start from the app retries
        }
    }

    static void stop(Context c) {
        try {
            c.startService(new Intent(c, MonitorService.class).setAction(ACT_STOP));
        } catch (Exception ignored) {
        }
    }

    static void alarm(Context c, String title, String text) {
        if (instance != null) {
            instance.ring(title, text);
            return;
        }
        Intent i = new Intent(c, MonitorService.class).setAction(ACT_ALARM)
                .putExtra(EXTRA_TITLE, title).putExtra(EXTRA_TEXT, text);
        try {
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
            else c.startService(i);
        } catch (Exception ignored) {
        }
    }

    static void stopAlarm(Context c) {
        if (instance != null) instance.silence();
        else {
            NotificationManager nm = (NotificationManager) c.getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(ID_ALARM);
        }
    }

    static boolean ringing() {
        return instance != null && instance.player != null;
    }

    // ------------------------------------------------------------------ service

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        channels(this);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String act = intent == null ? ACT_START : intent.getAction();
        if (ACT_STOP.equals(act)) {
            silence();
            if (foreground) stopForeground(true);
            foreground = false;
            releaseWake();
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACT_STOP_ALARM.equals(act)) {
            silence();
            if (!foreground) stopSelf();
            return START_NOT_STICKY;
        }
        goForeground(intent == null ? null : intent.getStringExtra(EXTRA_STATUS));
        if (ACT_ALARM.equals(act)) {
            ring(intent.getStringExtra(EXTRA_TITLE), intent.getStringExtra(EXTRA_TEXT));
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        silence();
        releaseWake();
        if (instance == this) instance = null;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    /** Updates the quiet "monitoring" notification text. */
    void updateStatus(String status) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null && foreground) nm.notify(ID_MONITOR, monitorNotification(status));
    }

    private void goForeground(String status) {
        Notification n = monitorNotification(status);
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(ID_MONITOR, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(ID_MONITOR, n);
        }
        foreground = true;
        if (wakeLock == null) {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null) {
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MPIApp:monitor");
                wakeLock.setReferenceCounted(false);
                wakeLock.acquire();
            }
        }
    }

    private void releaseWake() {
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        wakeLock = null;
    }

    private Notification monitorNotification(String status) {
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new NotificationCompat.Builder(this, CH_MONITOR)
                .setSmallIcon(R.drawable.ic_bell)
                .setColor(0xFF0F4271)
                .setContentTitle("MPI price alert is on")
                .setContentText(status == null || status.isEmpty() ? "Watching DIPC LMPs while you're signed in" : status)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setContentIntent(open)
                .build();
    }

    // ------------------------------------------------------------------ alarm

    void ring(String title, String text) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        Intent full = new Intent(this, AlarmActivity.class)
                .putExtra(EXTRA_TITLE, title).putExtra(EXTRA_TEXT, text)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent fullPi = PendingIntent.getActivity(this, 1, full,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent stopPi = PendingIntent.getService(this, 2,
                new Intent(this, MonitorService.class).setAction(ACT_STOP_ALARM),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        Notification n = new NotificationCompat.Builder(this, CH_ALARM)
                .setSmallIcon(R.drawable.ic_bell)
                .setColor(0xFFC62828)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(text))
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setFullScreenIntent(fullPi, true)
                .setContentIntent(fullPi)
                .setDeleteIntent(stopPi)          // closing the notification stops the alarm
                .addAction(R.drawable.ic_bell, "Dismiss", stopPi)
                .setAutoCancel(true)
                .build();
        if (nm != null) nm.notify(ID_ALARM, n);

        startSound();
        // show the alarm screen right away when possible (phone unlocked or locked)
        try {
            startActivity(full);
        } catch (Exception ignored) {
            // blocked from the background on newer Android: the full-screen notification covers it
        }
    }

    void silence() {
        if (player != null) {
            try {
                player.stop();
            } catch (Exception ignored) {
            }
            player.release();
            player = null;
        }
        if (vibrator != null) vibrator.cancel();
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) nm.cancel(ID_ALARM);
        AlarmActivity.closeIfOpen();
    }

    private void startSound() {
        if (player != null) return; // already ringing
        Uri uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
        if (uri == null) uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE);
        if (uri == null) uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
        try {
            player = new MediaPlayer();
            player.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build());
            player.setDataSource(this, uri);
            player.setLooping(true);
            player.prepare();
            player.start();
        } catch (Exception e) {
            if (player != null) player.release();
            player = null;
        }
        vibrator = (Vibrator) getSystemService(VIBRATOR_SERVICE);
        if (vibrator != null) {
            long[] pattern = {0, 800, 600, 800, 600};
            if (Build.VERSION.SDK_INT >= 26) vibrator.vibrate(VibrationEffect.createWaveform(pattern, 1));
            else vibrator.vibrate(pattern, 1);
        }
    }

    static void channels(Context c) {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = (NotificationManager) c.getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel mon = new NotificationChannel(CH_MONITOR, "Price monitoring", NotificationManager.IMPORTANCE_LOW);
        mon.setDescription("Shown while price alerts are being watched");
        nm.createNotificationChannel(mon);
        NotificationChannel al = new NotificationChannel(CH_ALARM, "Price alarms", NotificationManager.IMPORTANCE_HIGH);
        al.setDescription("Alarm when an LMP goes over your price cap or the SEC flag is Y");
        al.setSound(null, null);        // the app plays the alarm sound itself, looping until dismissed
        al.enableVibration(false);
        al.setBypassDnd(true);
        al.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        nm.createNotificationChannel(al);
    }
}
