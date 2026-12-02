package com.webspeak.ts3;

import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.ImageView;

/**
 * Animated launch screen: the artwork fades and settles in, then breathes while
 * a thin ring rotates around it. The visible splash is deliberately short
 * ({@link #HOLD_MS}); it exists to hide the first-frame jank of the connection
 * form, not to make the user wait.
 */
public final class SplashActivity extends Activity {

    private static final long HOLD_MS = 1900L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean launched;
    private boolean pending;
    private boolean resumed;

    /** Leave the splash; if the activity is backgrounded wait for onResume. */
    private void openMain() {
        if (launched || isFinishing()) return;
        if (!resumed) {
            pending = true;
            return;
        }
        launched = true;
        startActivity(new Intent(this, MainActivity.class));
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
        finish();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_splash);

        ImageView art = findViewById(R.id.splash_art);
        View ring = findViewById(R.id.splash_ring);

        // Entrance: small and transparent -> full size with a slight overshoot.
        art.setAlpha(0f);
        art.setScaleX(0.86f);
        art.setScaleY(0.86f);
        art.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(650L)
                .setInterpolator(new OvershootInterpolator(1.1f))
                .start();

        // Ring: fade in, then rotate forever (it is the visible "loading" cue).
        ring.setAlpha(0f);
        ring.animate().alpha(0.65f).setDuration(700L).start();
        ObjectAnimator spin = ObjectAnimator.ofFloat(ring, View.ROTATION, 0f, 360f);
        spin.setDuration(8000L);
        spin.setRepeatCount(ValueAnimator.INFINITE);
        spin.setInterpolator(new LinearInterpolator());
        spin.start();

        // Breathing starts after the entrance so the two animations never fight.
        handler.postDelayed(() -> {
            ObjectAnimator breathe = ObjectAnimator.ofPropertyValuesHolder(art,
                    PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.04f),
                    PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.04f));
            breathe.setDuration(1300L);
            breathe.setRepeatMode(ValueAnimator.REVERSE);
            breathe.setRepeatCount(ValueAnimator.INFINITE);
            breathe.setInterpolator(new AccelerateDecelerateInterpolator());
            breathe.start();
        }, 700L);

        handler.postDelayed(this::openMain, HOLD_MS);
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        if (pending) {
            pending = false;
            handler.postDelayed(this::openMain, 80L);
        }
    }

    @Override
    protected void onPause() {
        resumed = false;
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
