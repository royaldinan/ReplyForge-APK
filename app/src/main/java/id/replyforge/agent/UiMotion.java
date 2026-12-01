package id.replyforge.agent;

import android.annotation.SuppressLint;
import android.transition.AutoTransition;
import android.transition.TransitionManager;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.Interpolator;
import android.view.animation.PathInterpolator;
import android.widget.TextView;

import androidx.dynamicanimation.animation.DynamicAnimation;
import androidx.dynamicanimation.animation.SpringAnimation;
import androidx.dynamicanimation.animation.SpringForce;

/**
 * Tactile motion helpers for ReplyForge.
 * Uses smooth deceleration curves and SpringAnimation press feedback.
 */
public final class UiMotion {

    public static final Interpolator EASE_OUT_QUINT = new PathInterpolator(0.22f, 1f, 0.36f, 1f);

    private UiMotion() {}

    @SuppressLint("ClickableViewAccessibility")
    public static void attachPressScale(View view) {
        if (view == null) return;
        view.setOnTouchListener((v, event) -> {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                animateSpringScale(v, 0.97f);
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                animateSpringScale(v, 1.0f);
            }
            return false;
        });
    }

    private static void animateSpringScale(View view, float target) {
        SpringAnimation sx = new SpringAnimation(view, DynamicAnimation.SCALE_X, target);
        SpringAnimation sy = new SpringAnimation(view, DynamicAnimation.SCALE_Y, target);
        sx.getSpring()
                .setStiffness(SpringForce.STIFFNESS_MEDIUM)
                .setDampingRatio(SpringForce.DAMPING_RATIO_NO_BOUNCY);
        sy.getSpring()
                .setStiffness(SpringForce.STIFFNESS_MEDIUM)
                .setDampingRatio(SpringForce.DAMPING_RATIO_NO_BOUNCY);
        sx.start();
        sy.start();
    }

    public static void animateTabEnter(View view) {
        if (view == null) return;
        float offsetPx = 12f * view.getResources().getDisplayMetrics().density;
        view.setAlpha(0f);
        view.setTranslationY(offsetPx);
        view.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(220L)
                .setInterpolator(EASE_OUT_QUINT)
                .start();
    }

    public static void animateStepReveal(View view, boolean forward) {
        if (view == null) return;
        float offsetPx = (forward ? 24f : -24f) * view.getResources().getDisplayMetrics().density;
        view.setVisibility(View.VISIBLE);
        view.setAlpha(0f);
        view.setTranslationX(offsetPx);
        view.animate()
                .alpha(1f)
                .translationX(0f)
                .setDuration(240L)
                .setInterpolator(EASE_OUT_QUINT)
                .start();
    }

    public static void setTextWithRoll(TextView tv, String newText) {
        if (tv == null || newText == null) return;
        CharSequence current = tv.getText();
        if (current != null && newText.equals(current.toString())) {
            return;
        }
        float offsetPx = 8f * tv.getResources().getDisplayMetrics().density;
        tv.animate().cancel();
        tv.setAlpha(0.35f);
        tv.setTranslationY(offsetPx);
        tv.setText(newText);
        tv.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(190L)
                .setInterpolator(EASE_OUT_QUINT)
                .start();
    }

    public static void setVisibilitySmooth(ViewGroup parent, View target, int visibility) {
        if (target == null || target.getVisibility() == visibility) return;
        if (parent != null) {
            AutoTransition transition = new AutoTransition();
            transition.setDuration(220L);
            transition.setInterpolator(EASE_OUT_QUINT);
            TransitionManager.beginDelayedTransition(parent, transition);
        }
        target.setVisibility(visibility);
    }
}
