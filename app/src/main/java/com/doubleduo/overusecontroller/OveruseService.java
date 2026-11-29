package com.doubleduo.overusecontroller;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.telephony.PhoneStateListener;
import android.telephony.TelephonyManager;
import android.util.Log;
import android.view.WindowManager;

public class OveruseService extends Service {
    private static final String TAG = "OveruseService";

    private static final String CHANNEL_STATUS = "overuse_status";
    private static final String CHANNEL_EVENTS = "overuse_events";
    private static final int NOTIFICATION_ID = 2401;
    private static final int EVENT_NOTIFICATION_ID = 2402;

    static final int MAX_STAGE = 5;
    static final long GRACE_MS = 10L * 60L * 1000L;
    static final long STAGE_UP_INTERVAL_MS = 2L * 60L * 1000L;
    static final long RECOVERY_INTERVAL_MS = 1L * 60L * 1000L;
    private static final long TICK_MS = 1000L;
    private static final long VISUAL_TICK_MS = 500L;
    private static final long SAVE_EVERY_MS = 15_000L;
    private static final long OVERLAY_CHECK_EVERY_MS = 5_000L;

    private static final float[] STAGE_ANIMATION_SCALE = {1.0f, 1.15f, 1.35f, 1.65f, 2.0f, 2.5f};

    public static final String ACTION_SET_STAGE = "com.doubleduo.overusecontroller.SET_STAGE";
    public static final String EXTRA_STAGE = "stage";

    /** Read-only view of the service state for MainActivity (same process). */
    static final class Status {
        boolean running;
        int stage;
        boolean screenOn;
        boolean inCall;
        boolean overlayShown;
        long screenOnAccumMs;
        long nextStageUpAtMs;
    }

    private static OveruseService instance;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private WindowManager windowManager;
    private OveruseOverlayView overlayView;
    private boolean overlayAdded;
    private StageStore store;
    private boolean screenOn = true;
    private boolean inCall;
    private boolean ticking;
    private long lastTickElapsed;
    private long lastSaveElapsed;
    private long lastOverlayCheckElapsed;
    private BroadcastReceiver screenReceiver;
    private TelephonyManager telephonyManager;
    private PhoneStateListener callListener;

    public static void start(Context context) {
        send(context, new Intent(context, OveruseService.class));
    }

    public static void setStageForTest(Context context, int stage) {
        Intent i = new Intent(context, OveruseService.class);
        i.setAction(ACTION_SET_STAGE);
        i.putExtra(EXTRA_STAGE, stage);
        send(context, i);
    }

    private static void send(Context context, Intent i) {
        if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(i);
        else context.startService(i);
    }

    static Status getStatus() {
        Status s = new Status();
        OveruseService svc = instance;
        if (svc == null || svc.store == null) return s;
        s.running = true;
        s.stage = svc.store.stage;
        s.screenOn = svc.screenOn;
        s.inCall = svc.inCall;
        s.overlayShown = svc.overlayAdded;
        s.screenOnAccumMs = svc.store.screenOnAccumMs;
        s.nextStageUpAtMs = svc.store.nextStageUpAtMs;
        return s;
    }

    // ---------------------------------------------------------------- lifecycle

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        createChannelsIfNeeded();
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        store = new StageStore(this, GRACE_MS);

        long now = SystemClock.elapsedRealtime();
        restoreAfterRestart(now);

        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        screenOn = pm == null || pm.isInteractive();

        startForeground(NOTIFICATION_ID, buildStatusNotification());
        registerScreenReceiver();
        registerCallListener();

        // Re-apply side effects for the restored stage (overlay, animation scale).
        applyAnimationScaleForStage();
        if (screenOn) onScreenOn(now); else onScreenOff(now);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_SET_STAGE.equals(intent.getAction())) {
            if (BuildConfig.DEBUG) {
                int requested = intent.getIntExtra(EXTRA_STAGE, store.stage);
                setStage(requested, true);
                if (store.stage > 0) {
                    store.nextStageUpAtMs = store.screenOnAccumMs + STAGE_UP_INTERVAL_MS;
                }
                save(SystemClock.elapsedRealtime());
            } else {
                Log.w(TAG, "Ignoring SET_STAGE in a release build");
            }
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        stopTicking();
        save(SystemClock.elapsedRealtime());
        if (screenReceiver != null) {
            try { unregisterReceiver(screenReceiver); } catch (Throwable ignored) {}
        }
        if (telephonyManager != null && callListener != null) {
            try { telephonyManager.listen(callListener, PhoneStateListener.LISTEN_NONE); } catch (Throwable ignored) {}
        }
        removeOverlay();
        instance = null;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    /**
     * Works out how much screen-off recovery happened while the process was dead.
     * After a reboot elapsedRealtime restarts from 0, so the wall clock is used for
     * the gap and the whole time the phone was down counts as screen-off time.
     */
    private void restoreAfterRestart(long now) {
        if (!store.hasSavedState()) return;
        boolean rebooted = now < store.savedElapsed;
        if (rebooted) {
            long gap = Math.max(0L, System.currentTimeMillis() - store.savedWall);
            long carried = store.offAnchorElapsed >= 0
                    ? Math.max(0L, store.savedElapsed - store.offAnchorElapsed) : 0L;
            store.offAnchorElapsed = now - gap - carried;
        }
        // Not rebooted: elapsedRealtime is still valid, so offAnchorElapsed is used as-is.
    }

    // ---------------------------------------------------------------- screen

    private void registerScreenReceiver() {
        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_SCREEN_ON);
        f.addAction(Intent.ACTION_SCREEN_OFF);
        f.addAction(Intent.ACTION_SHUTDOWN);
        screenReceiver = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                long now = SystemClock.elapsedRealtime();
                String action = intent.getAction();
                if (Intent.ACTION_SCREEN_ON.equals(action)) onScreenOn(now);
                else if (Intent.ACTION_SCREEN_OFF.equals(action)) onScreenOff(now);
                else if (Intent.ACTION_SHUTDOWN.equals(action)) save(now);
            }
        };
        registerReceiver(screenReceiver, f);
    }

    private void onScreenOn(long now) {
        screenOn = true;
        applyRecovery(now);
        store.offAnchorElapsed = -1L;
        lastTickElapsed = now;
        applyOverlayStage();
        startTicking();
        save(now);
    }

    private void onScreenOff(long now) {
        if (ticking) accumulateScreenOn(now);
        screenOn = false;
        stopTicking();
        if (store.offAnchorElapsed < 0) store.offAnchorElapsed = now;
        save(now);
    }

    /**
     * The CPU sleeps while the screen is off, so a periodic timer cannot count
     * recovery. Instead the screen-off start is remembered and every full
     * RECOVERY_INTERVAL_MS since then lowers the stage by one.
     */
    private void applyRecovery(long now) {
        if (store.offAnchorElapsed < 0) return;
        long offMs = now - store.offAnchorElapsed;
        if (store.stage <= 0 || offMs < RECOVERY_INTERVAL_MS) return;
        int steps = (int) Math.min(store.stage, offMs / RECOVERY_INTERVAL_MS);
        store.offAnchorElapsed += steps * RECOVERY_INTERVAL_MS;
        setStage(store.stage - steps, true);
    }

    // ---------------------------------------------------------------- ticking

    private void startTicking() {
        if (ticking) return;
        ticking = true;
        handler.post(tickRunnable);
        handler.post(visualRunnable);
    }

    private void stopTicking() {
        ticking = false;
        handler.removeCallbacks(tickRunnable);
        handler.removeCallbacks(visualRunnable);
    }

    private final Runnable tickRunnable = new Runnable() {
        @Override public void run() {
            long now = SystemClock.elapsedRealtime();
            accumulateScreenOn(now);

            if (store.stage > 0 && now - lastOverlayCheckElapsed >= OVERLAY_CHECK_EVERY_MS) {
                lastOverlayCheckElapsed = now;
                // Undo a revoked overlay permission and retry a failed addView.
                SystemTweaks.grantOwnOverlayPermission(OveruseService.this);
                applyOverlayStage();
            }
            if (now - lastSaveElapsed >= SAVE_EVERY_MS) save(now);
            if (ticking) handler.postDelayed(this, TICK_MS);
        }
    };

    private final Runnable visualRunnable = new Runnable() {
        @Override public void run() {
            if (overlayView != null && overlayAdded) overlayView.tickVisuals();
            if (ticking) handler.postDelayed(this, VISUAL_TICK_MS);
        }
    };

    private void accumulateScreenOn(long now) {
        long delta = Math.max(0L, now - lastTickElapsed);
        lastTickElapsed = now;
        if (inCall) return; // Time on a call does not count as overuse.

        store.screenOnAccumMs += delta;
        if (store.stage == 0 && store.screenOnAccumMs >= GRACE_MS) {
            setStage(1, true);
            store.nextStageUpAtMs = store.screenOnAccumMs + STAGE_UP_INTERVAL_MS;
        } else if (store.stage > 0 && store.stage < MAX_STAGE
                && store.screenOnAccumMs >= store.nextStageUpAtMs) {
            setStage(store.stage + 1, true);
            store.nextStageUpAtMs = store.screenOnAccumMs + STAGE_UP_INTERVAL_MS;
        }
    }

    // ---------------------------------------------------------------- stage

    private void setStage(int newStage, boolean notifyUser) {
        int clamped = Math.max(0, Math.min(MAX_STAGE, newStage));
        int old = store.stage;
        if (clamped == old) return;
        store.stage = clamped;

        if (clamped == 0) {
            store.screenOnAccumMs = 0L;
            store.nextStageUpAtMs = GRACE_MS;
        }
        applyAnimationScaleForStage();
        applyOverlayStage();
        updateStatusNotification();
        if (notifyUser) {
            boolean up = clamped > old;
            notifyEvent(up ? "단계가 높아졌습니다" : "단계가 낮아졌습니다", "현재 " + clamped + "단계입니다");
        }
        save(SystemClock.elapsedRealtime());
    }

    private void applyAnimationScaleForStage() {
        if (store.stage <= 0) {
            if (store.hasOriginalAnimationScales()) {
                float[] orig = store.getOriginalAnimationScales(SystemTweaks.ANIMATION_KEYS.length);
                if (SystemTweaks.applyAnimationScales(this, orig)) store.clearOriginalAnimationScales();
            }
            return;
        }
        if (!store.hasOriginalAnimationScales()) {
            store.saveOriginalAnimationScales(SystemTweaks.readAnimationScales(this));
        }
        float s = STAGE_ANIMATION_SCALE[Math.min(store.stage, STAGE_ANIMATION_SCALE.length - 1)];
        float[] scales = new float[SystemTweaks.ANIMATION_KEYS.length];
        for (int i = 0; i < scales.length; i++) scales[i] = s;
        SystemTweaks.applyAnimationScales(this, scales);
    }

    // ---------------------------------------------------------------- overlay

    /** The overlay only exists while it is needed: stage > 0, screen on, not on a call. */
    private void applyOverlayStage() {
        if (store.stage <= 0 || inCall) {
            removeOverlay();
            return;
        }
        if (!screenOn) return;
        ensureOverlay();
        if (overlayView != null) overlayView.setStage(store.stage);
    }

    private void ensureOverlay() {
        if (overlayAdded || windowManager == null) return;
        SystemTweaks.grantOwnOverlayPermission(this);
        if (overlayView == null) overlayView = new OveruseOverlayView(this);
        int type = Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_SYSTEM_ALERT;
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        try {
            windowManager.addView(overlayView, lp);
            overlayAdded = true;
        } catch (Throwable t) {
            overlayAdded = false;
            Log.w(TAG, "addView failed (overlay permission?)", t);
        }
    }

    /**
     * Removing the window at stage 0 matters on Android 6/7: any visible
     * SYSTEM_ALERT_WINDOW, even a transparent one, triggers "Screen overlay
     * detected" and blocks permission dialogs.
     */
    private void removeOverlay() {
        if (!overlayAdded || windowManager == null || overlayView == null) return;
        try {
            windowManager.removeView(overlayView);
        } catch (Throwable ignored) {}
        overlayAdded = false;
    }

    // ---------------------------------------------------------------- calls

    private void registerCallListener() {
        try {
            telephonyManager = (TelephonyManager) getSystemService(TELEPHONY_SERVICE);
            if (telephonyManager == null) return;
            callListener = new PhoneStateListener() {
                @Override public void onCallStateChanged(int state, String incomingNumber) {
                    boolean nowInCall = state != TelephonyManager.CALL_STATE_IDLE;
                    if (nowInCall == inCall) return;
                    long now = SystemClock.elapsedRealtime();
                    if (ticking) accumulateScreenOn(now); // count time up to the call
                    inCall = nowInCall;
                    lastTickElapsed = now;
                    applyOverlayStage();
                    updateStatusNotification();
                }
            };
            telephonyManager.listen(callListener, PhoneStateListener.LISTEN_CALL_STATE);
        } catch (Throwable t) {
            Log.w(TAG, "Call state listener unavailable", t);
        }
    }

    // ---------------------------------------------------------------- persistence

    private void save(long now) {
        lastSaveElapsed = now;
        store.save(now, System.currentTimeMillis());
    }

    // ---------------------------------------------------------------- notifications

    private void createChannelsIfNeeded() {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;
        nm.createNotificationChannel(new NotificationChannel(
                CHANNEL_STATUS, "상태", NotificationManager.IMPORTANCE_LOW));
        nm.createNotificationChannel(new NotificationChannel(
                CHANNEL_EVENTS, "단계 변경", NotificationManager.IMPORTANCE_DEFAULT));
    }

    private Notification.Builder builder(String channel) {
        Intent openIntent = new Intent(this, MainActivity.class);
        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) piFlags |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent pi = PendingIntent.getActivity(this, 0, openIntent, piFlags);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, channel)
                : new Notification.Builder(this);
        return b.setSmallIcon(android.R.drawable.ic_dialog_info).setContentIntent(pi);
    }

    private Notification buildStatusNotification() {
        int stage = store == null ? 0 : store.stage;
        String text = "현재 " + stage + "단계" + (inCall ? " (통화 중 일시정지)" : "");
        return builder(CHANNEL_STATUS)
                .setContentTitle("과의존 완화 동작 중")
                .setContentText(text)
                .setOngoing(true)
                .setPriority(Notification.PRIORITY_LOW)
                .build();
    }

    private void updateStatusNotification() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(NOTIFICATION_ID, buildStatusNotification());
    }

    private void notifyEvent(String title, String text) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;
        nm.notify(EVENT_NOTIFICATION_ID, builder(CHANNEL_EVENTS)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .setOngoing(false)
                .build());
    }
}
