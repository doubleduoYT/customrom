package com.doubleduo.overusecontroller;

import android.app.AppOpsManager;
import android.content.ContentResolver;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.IBinder;
import android.provider.Settings;
import android.util.Log;

import java.lang.reflect.Method;

/**
 * Privileged tweaks that only work when the app is installed in /system/priv-app.
 * Every call is best-effort: on failure it logs and returns false instead of crashing.
 */
final class SystemTweaks {
    private static final String TAG = "OveruseTweaks";

    /** Order matches IWindowManager.setAnimationScale(which, ...): 0 window, 1 transition, 2 animator. */
    static final String[] ANIMATION_KEYS = {
            Settings.Global.WINDOW_ANIMATION_SCALE,
            Settings.Global.TRANSITION_ANIMATION_SCALE,
            Settings.Global.ANIMATOR_DURATION_SCALE,
    };

    private static final int OP_SYSTEM_ALERT_WINDOW_FALLBACK = 24;

    private SystemTweaks() {}

    static boolean hasPermission(Context context, String permission) {
        return context.checkCallingOrSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    static boolean canDrawOverlays(Context context) {
        return Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(context);
    }

    static float[] readAnimationScales(Context context) {
        ContentResolver cr = context.getContentResolver();
        float[] out = new float[ANIMATION_KEYS.length];
        for (int i = 0; i < ANIMATION_KEYS.length; i++) {
            out[i] = Settings.Global.getFloat(cr, ANIMATION_KEYS[i], 1.0f);
        }
        return out;
    }

    /**
     * Applies animation scales. On Android 7 WindowManager does not watch these
     * settings, so writing Settings.Global alone only takes effect after a reboot.
     * IWindowManager.setAnimationScale applies them immediately (and persists them).
     */
    static boolean applyAnimationScales(Context context, float[] scales) {
        boolean ok = false;
        Object wm = windowManagerService();
        if (wm != null) {
            try {
                Method m = wm.getClass().getMethod("setAnimationScale", int.class, float.class);
                for (int i = 0; i < scales.length; i++) m.invoke(wm, i, scales[i]);
                ok = true;
            } catch (Throwable t) {
                Log.w(TAG, "IWindowManager.setAnimationScale failed", t);
            }
        }
        try {
            ContentResolver cr = context.getContentResolver();
            for (int i = 0; i < scales.length; i++) {
                Settings.Global.putFloat(cr, ANIMATION_KEYS[i], scales[i]);
            }
            ok = true;
        } catch (Throwable t) {
            Log.w(TAG, "Settings.Global write failed (WRITE_SECURE_SETTINGS missing?)", t);
        }
        return ok;
    }

    private static Object windowManagerService() {
        try {
            Class<?> sm = Class.forName("android.os.ServiceManager");
            IBinder binder = (IBinder) sm.getMethod("getService", String.class).invoke(null, "window");
            Class<?> stub = Class.forName("android.view.IWindowManager$Stub");
            return stub.getMethod("asInterface", IBinder.class).invoke(null, binder);
        } catch (Throwable t) {
            Log.w(TAG, "IWindowManager unavailable", t);
            return null;
        }
    }

    /**
     * Grants this app's SYSTEM_ALERT_WINDOW app-op to itself. Works on Android 7
     * when the app holds the privileged UPDATE_APP_OPS_STATS permission.
     */
    static boolean grantOwnOverlayPermission(Context context) {
        if (canDrawOverlays(context)) return true;
        try {
            AppOpsManager aom = (AppOpsManager) context.getSystemService(Context.APP_OPS_SERVICE);
            int op = OP_SYSTEM_ALERT_WINDOW_FALLBACK;
            try {
                op = AppOpsManager.class.getField("OP_SYSTEM_ALERT_WINDOW").getInt(null);
            } catch (Throwable ignored) {}
            Method setMode = AppOpsManager.class.getMethod(
                    "setMode", int.class, int.class, String.class, int.class);
            setMode.invoke(aom, op, context.getApplicationInfo().uid,
                    context.getPackageName(), AppOpsManager.MODE_ALLOWED);
        } catch (Throwable t) {
            Log.w(TAG, "Could not self-grant overlay app-op", t);
        }
        return canDrawOverlays(context);
    }
}
