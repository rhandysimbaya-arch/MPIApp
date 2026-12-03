package com.rb.mpiapp;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;

import androidx.core.app.NotificationCompat;

/**
 * Rings a price alert: the app's alarm tone on a loop (with vibration if switched on), an alarm
 * notification and the full-screen alarm screen. It rings until the user dismisses it.
 * No notification stays in the tray otherwise.
 */
final class AlarmPlayer {

    static final String EXTRA_TITLE = "title", EXTRA_TEXT = "text";
    static final String ACT_STOP = "com.rb.mpiapp.STOP_ALARM";
    private static final String CH_ALARM = "price_alarm";
    private static final int ID_ALARM = 2;

    private static MediaPlayer player;
    private static Vibrator vibrator;

    private AlarmPlayer() {
    }

    static boolean ringing() {
        return player != null;
    }

    static void ring(Context ctx, String title, String text) {
        Context c = ctx.getApplicationContext();
        channel(c);
        Intent full = new Intent(c, AlarmActivity.class)
                .putExtra(EXTRA_TITLE, title).putExtra(EXTRA_TEXT, text)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent fullPi = PendingIntent.getActivity(c, 1, full,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent stopPi = PendingIntent.getBroadcast(c, 2,
                new Intent(c, StopReceiver.class).setAction(ACT_STOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        Notification n = new NotificationCompat.Builder(c, CH_ALARM)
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
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        try {
            if (nm != null) nm.notify(ID_ALARM, n);
        } catch (SecurityException ignored) {
            // notifications not allowed: the alarm screen and sound still work while the app is open
        }
        startSound(c);
        try {
            c.startActivity(full);
        } catch (Exception ignored) {
            // the full-screen notification covers this when the app can't open screens itself
        }
    }

    static void stop(Context ctx) {
        Context c = ctx.getApplicationContext();
        if (player != null) {
            try {
                player.stop();
            } catch (Exception ignored) {
            }
            player.release();
            player = null;
        }
        if (vibrator != null) {
            vibrator.cancel();
            vibrator = null;
        }
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) nm.cancel(ID_ALARM);
        AlarmActivity.closeIfOpen();
    }

    private static void startSound(Context c) {
        if (player != null) return; // already ringing
        Uri tone = Uri.parse("android.resource://" + c.getPackageName() + "/" + R.raw.alarm_tone);
        try {
            player = new MediaPlayer();
            player.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build());
            player.setDataSource(c, tone);
            player.setLooping(true);
            player.prepare();
            player.start();
        } catch (Exception e) {
            if (player != null) player.release();
            player = null;
        }
        if (PriceAlerts.vibrateOn(c)) {
            vibrator = (Vibrator) c.getSystemService(Context.VIBRATOR_SERVICE);
            if (vibrator != null) {
                long[] pattern = {0, 800, 600, 800, 600};
                if (Build.VERSION.SDK_INT >= 26) vibrator.vibrate(VibrationEffect.createWaveform(pattern, 1));
                else vibrator.vibrate(pattern, 1);
            }
        }
    }

    private static void channel(Context c) {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel al = new NotificationChannel(CH_ALARM, "Price alarms", NotificationManager.IMPORTANCE_HIGH);
        al.setDescription("Alarm when an LMP goes over your price cap or the SEC flag is Y");
        al.setSound(null, null);        // the app plays its own alarm tone, looping until dismissed
        al.enableVibration(false);      // the app vibrates itself, if switched on
        al.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        nm.createNotificationChannel(al);
        nm.deleteNotificationChannel("monitor"); // old "price alert is on" notification, no longer used
    }

    /** "Dismiss" on the notification, or swiping it away, stops the alarm. */
    public static class StopReceiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context c, Intent i) {
            stop(c);
        }
    }
}
