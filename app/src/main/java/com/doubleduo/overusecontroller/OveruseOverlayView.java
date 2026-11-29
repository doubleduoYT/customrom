package com.doubleduo.overusecontroller;

import android.content.Context;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;

import java.util.Random;

public class OveruseOverlayView extends FrameLayout {
    /** Pick a new target color every N visual ticks (500 ms each => 2 s). */
    private static final int TICKS_PER_TARGET = 4;
    /** Fraction of the way the color moves toward its target on each tick. */
    private static final float COLOR_STEP = 0.3f;

    private final View colorLayer;
    private final ImageView[] blockers = new ImageView[5];
    private final Random random = new Random();
    private int stage = 0;

    private final float[] currentHsv = new float[3];
    private final float[] targetHsv = new float[3];
    private int ticksUntilNewTarget = 0;

    public OveruseOverlayView(Context context) {
        super(context);
        colorLayer = new View(context);
        addView(colorLayer, new FrameLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        for (int i = 0; i < blockers.length; i++) {
            ImageView image = new ImageView(context);
            image.setImageResource(R.drawable.overuse_mask);
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            image.setAlpha(0f);
            addView(image, new FrameLayout.LayoutParams(
                    LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.CENTER));
            blockers[i] = image;
        }
        pickTarget(currentHsv);
    }

    public void setStage(int newStage) {
        stage = Math.max(0, Math.min(5, newStage));
        updateVisuals();
    }

    public void tickVisuals() {
        updateVisuals();
    }

    /**
     * Calm, muted hues only. Red/magenta (330°-40°) and full saturation are left out,
     * and the color drifts toward its target instead of jumping, so the whole screen
     * never flashes. Large saturated red flashes are the main photosensitivity risk.
     */
    private void pickTarget(float[] out) {
        out[0] = 40f + random.nextFloat() * 290f;      // hue 40..330
        out[1] = 0.30f + random.nextFloat() * 0.25f;   // saturation 0.30..0.55
        out[2] = 0.75f + random.nextFloat() * 0.15f;   // value 0.75..0.90
    }

    private void stepColor() {
        if (--ticksUntilNewTarget <= 0) {
            pickTarget(targetHsv);
            ticksUntilNewTarget = TICKS_PER_TARGET;
        }
        // Plain linear interpolation keeps the hue inside the allowed 40..330 range.
        currentHsv[0] += (targetHsv[0] - currentHsv[0]) * COLOR_STEP;
        currentHsv[1] += (targetHsv[1] - currentHsv[1]) * COLOR_STEP;
        currentHsv[2] += (targetHsv[2] - currentHsv[2]) * COLOR_STEP;
    }

    private void updateVisuals() {
        if (stage <= 0) {
            colorLayer.setBackgroundColor(Color.TRANSPARENT);
            for (ImageView blocker : blockers) blocker.setAlpha(0f);
            return;
        }

        stepColor();
        int alpha = Math.min(170, 20 + stage * 30);
        colorLayer.setBackgroundColor(Color.HSVToColor(alpha, currentHsv));

        // The blockers intentionally jump in coarse steps (low-FPS look), but they
        // are partially transparent images, not full-screen flashes.
        for (int i = 0; i < blockers.length; i++) {
            ImageView blocker = blockers[i];
            if (i < stage) {
                blocker.setAlpha(Math.min(0.85f, 0.18f + stage * 0.12f));
                float offset = (stage * 3f) * (i + 1);
                blocker.setTranslationX((random.nextBoolean() ? 1 : -1) * offset);
                blocker.setTranslationY((random.nextBoolean() ? 1 : -1) * offset);
                blocker.setRotation((random.nextFloat() - 0.5f) * stage * 2.5f);
                blocker.setScaleX(1f + stage * 0.015f);
                blocker.setScaleY(1f + stage * 0.015f);
            } else {
                blocker.setAlpha(0f);
            }
        }
    }
}
