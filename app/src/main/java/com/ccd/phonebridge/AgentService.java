package com.ccd.phonebridge;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.IBinder;
import android.util.DisplayMetrics;

/** Foreground service: owns the HTTP server and (optionally) the screen capture. */
public class AgentService extends Service {

    public static final String EXTRA_RESULT_CODE = "resultCode";
    public static final String EXTRA_DATA = "data";
    public static final String ACTION_STOP = "com.ccd.phonebridge.STOP";

    private static final String CHANNEL = "phonebridge";
    private static final int NOTIF_ID = 42;

    private static volatile AgentService sInstance;
    public static boolean isRunning() { return sInstance != null; }
    public static boolean isSharing() { return sInstance != null && sInstance.capture != null && sInstance.capture.isActive(); }

    private HttpServer http;
    private ScreenCapture capture;
    private int port;

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        sInstance = this;
        port = Prefs.port(this);
        String token = Prefs.token(this);

        startForegroundNotice();

        // Optional screen sharing (only if the user granted MediaProjection)
        if (intent != null && intent.hasExtra(EXTRA_DATA)) {
            int resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0);
            Intent data = intent.getParcelableExtra(EXTRA_DATA);
            try {
                MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
                MediaProjection mp = mpm.getMediaProjection(resultCode, data);
                DisplayMetrics dm = getResources().getDisplayMetrics();
                capture = new ScreenCapture();
                capture.start(mp, dm.widthPixels, dm.heightPixels, dm.densityDpi);
            } catch (Exception ignored) {
                capture = null;
            }
        }

        if (http == null) {
            http = new HttpServer(port, token, this, capture);
            try { http.start(); } catch (Exception e) { stopSelf(); return START_NOT_STICKY; }
        }
        return START_STICKY;
    }

    private void startForegroundNotice() {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW);
            nm.createNotificationChannel(ch);
        }
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));

        Notification.Builder b = (Build.VERSION.SDK_INT >= 26)
                ? new Notification.Builder(this, CHANNEL)
                : new Notification.Builder(this);
        b.setContentTitle(getString(R.string.app_name))
                .setContentText("포트 " + port + " · 제어 활성")
                .setSmallIcon(android.R.drawable.ic_menu_share)
                .setOngoing(true)
                .setContentIntent(pi);

        Notification n = b.build();
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } else if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } else {
            startForeground(NOTIF_ID, n);
        }
    }

    @Override
    public void onDestroy() {
        if (http != null) { http.stop(); http = null; }
        if (capture != null) { capture.stop(); capture = null; }
        if (sInstance == this) sInstance = null;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
