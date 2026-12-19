package com.ninebot.lab;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.animation.StateListAnimator;
import android.animation.ValueAnimator;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.DecelerateInterpolator;

import java.util.WeakHashMap;

/** Shared motion for controls and expandable content. */
final class AppMotion {
    private static final WeakHashMap<View, Expansion> expansions = new WeakHashMap<>();
    private static final WeakHashMap<View, ValueAnimator> selections = new WeakHashMap<>();

    private AppMotion() { }

    static void pressFeedback(View view) {
        StateListAnimator states = new StateListAnimator();
        states.addState(new int[]{android.R.attr.state_pressed, android.R.attr.state_enabled}, scale(view, .97f, 85));
        states.addState(new int[]{}, scale(view, 1f, 180));
        view.setStateListAnimator(states);
    }

    private static AnimatorSet scale(View view, float target, long duration) {
        AnimatorSet animation = new AnimatorSet();
        animation.playTogether(ObjectAnimator.ofFloat(view, View.SCALE_X, target),
                ObjectAnimator.ofFloat(view, View.SCALE_Y, target));
        animation.setDuration(duration);
        animation.setInterpolator(new DecelerateInterpolator(1.7f));
        return animation;
    }

    static void selectionFeedback(View view) {
        if (!view.isLaidOut() || !ValueAnimator.areAnimatorsEnabled()) return;
        ValueAnimator previous = selections.remove(view);
        if (previous != null) previous.cancel();
        ValueAnimator animation = ValueAnimator.ofFloat(.65f, 1f);
        animation.setDuration(180);
        animation.setInterpolator(new DecelerateInterpolator());
        animation.addUpdateListener(frame -> view.setAlpha((float) frame.getAnimatedValue()));
        animation.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator ignored) {
                if (selections.get(view) == animation) selections.remove(view);
                view.setAlpha(1f);
            }
        });
        selections.put(view, animation);
        animation.start();
    }

    static boolean toggleExpansion(View view) {
        Expansion previous = expansions.get(view);
        boolean expand = previous == null ? view.getVisibility() != View.VISIBLE : !previous.expand;
        int currentHeight = view.getVisibility() == View.VISIBLE ? view.getHeight() : 0;
        float currentAlpha = view.getVisibility() == View.VISIBLE ? view.getAlpha() : 0f;
        if (previous != null) previous.animation.cancel();
        ViewGroup.LayoutParams params = view.getLayoutParams();
        if (params == null) return expand;
        View parent = view.getParent() instanceof View ? (View) view.getParent() : null;
        if (parent == null || !parent.isLaidOut() || !ValueAnimator.areAnimatorsEnabled()) {
            view.setVisibility(expand ? View.VISIBLE : View.GONE);
            params.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            view.setLayoutParams(params);
            view.setAlpha(1f);
            return expand;
        }
        int width = parent.getWidth() - parent.getPaddingLeft() - parent.getPaddingRight();
        if (params instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams margins = (ViewGroup.MarginLayoutParams) params;
            width -= margins.leftMargin + margins.rightMargin;
        }
        view.measure(View.MeasureSpec.makeMeasureSpec(Math.max(0, width), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int targetHeight = expand ? view.getMeasuredHeight() : 0;
        view.setVisibility(View.VISIBLE);
        params.height = currentHeight;
        view.setLayoutParams(params);
        view.setAlpha(currentAlpha);
        ValueAnimator animation = ValueAnimator.ofFloat(0f, 1f);
        Expansion transition = new Expansion(animation, expand);
        expansions.put(view, transition);
        animation.setDuration(expand ? 240 : 190);
        animation.setInterpolator(new AccelerateDecelerateInterpolator());
        animation.addUpdateListener(frame -> {
            float fraction = (float) frame.getAnimatedValue();
            params.height = Math.round(currentHeight + (targetHeight - currentHeight) * fraction);
            view.setLayoutParams(params);
            view.setAlpha(currentAlpha + ((expand ? 1f : 0f) - currentAlpha) * fraction);
        });
        animation.addListener(new AnimatorListenerAdapter() {
            private boolean canceled;
            @Override public void onAnimationCancel(Animator ignored) { canceled = true; }
            @Override public void onAnimationEnd(Animator ignored) {
                if (expansions.get(view) != transition) return;
                expansions.remove(view);
                if (canceled) return;
                view.setVisibility(expand ? View.VISIBLE : View.GONE);
                params.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                view.setLayoutParams(params);
                view.setAlpha(1f);
            }
        });
        animation.start();
        return expand;
    }

    private static final class Expansion {
        final ValueAnimator animation;
        final boolean expand;
        Expansion(ValueAnimator animation, boolean expand) { this.animation = animation; this.expand = expand; }
    }
}
