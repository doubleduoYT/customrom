package com.doubleduo.overusecontroller;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Persists everything the service needs to survive a process restart or a
 * reboot, so force-stopping the app no longer resets the stage to 0.
 */
final class StageStore {
    private static final String PREFS = "overuse_state";

    private static final String K_STAGE = "stage";
    private static final String K_ON_ACCUM = "screen_on_accum_ms";
    private static final String K_NEXT_UP = "next_stage_up_at_ms";
    private static final String K_OFF_ANCHOR = "off_anchor_elapsed";
    private static final String K_SAVED_ELAPSED = "saved_elapsed";
    private static final String K_SAVED_WALL = "saved_wall";
    private static final String K_ANIM_SAVED = "anim_saved";
    private static final String K_ANIM_PREFIX = "anim_orig_";

    int stage;
    long screenOnAccumMs;
    long nextStageUpAtMs;
    /** elapsedRealtime from which screen-off recovery is counted; -1 while the screen is on. */
    long offAnchorElapsed = -1L;
    long savedElapsed;
    long savedWall;

    private final SharedPreferences prefs;

    StageStore(Context context, long defaultNextStageUpAtMs) {
        prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        stage = prefs.getInt(K_STAGE, 0);
        screenOnAccumMs = prefs.getLong(K_ON_ACCUM, 0L);
        nextStageUpAtMs = prefs.getLong(K_NEXT_UP, defaultNextStageUpAtMs);
        offAnchorElapsed = prefs.getLong(K_OFF_ANCHOR, -1L);
        savedElapsed = prefs.getLong(K_SAVED_ELAPSED, 0L);
        savedWall = prefs.getLong(K_SAVED_WALL, 0L);
    }

    void save(long nowElapsed, long nowWall) {
        savedElapsed = nowElapsed;
        savedWall = nowWall;
        prefs.edit()
                .putInt(K_STAGE, stage)
                .putLong(K_ON_ACCUM, screenOnAccumMs)
                .putLong(K_NEXT_UP, nextStageUpAtMs)
                .putLong(K_OFF_ANCHOR, offAnchorElapsed)
                .putLong(K_SAVED_ELAPSED, savedElapsed)
                .putLong(K_SAVED_WALL, savedWall)
                .apply();
    }

    boolean hasSavedState() {
        return prefs.contains(K_SAVED_ELAPSED);
    }

    // --- Original animation scales, so stage 0 restores the user's own values ---

    boolean hasOriginalAnimationScales() {
        return prefs.getBoolean(K_ANIM_SAVED, false);
    }

    void saveOriginalAnimationScales(float[] scales) {
        SharedPreferences.Editor e = prefs.edit().putBoolean(K_ANIM_SAVED, true);
        for (int i = 0; i < scales.length; i++) e.putFloat(K_ANIM_PREFIX + i, scales[i]);
        e.commit();
    }

    float[] getOriginalAnimationScales(int count) {
        float[] out = new float[count];
        for (int i = 0; i < count; i++) out[i] = prefs.getFloat(K_ANIM_PREFIX + i, 1.0f);
        return out;
    }

    void clearOriginalAnimationScales() {
        prefs.edit().putBoolean(K_ANIM_SAVED, false).commit();
    }
}
