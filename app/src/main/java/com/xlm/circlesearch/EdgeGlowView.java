package com.xlm.circlesearch;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

/**
 * One UI 8.0 风格唤起边缘流光：圈选层出现时沿屏幕四周扫过一次青蓝紫光环（约 460ms），
 * 播完自动隐藏不占性能。
 */
final class EdgeGlowView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint innerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private float progress;
    private ValueAnimator anim;

    EdgeGlowView(Context c) {
        super(c);
        setClickable(false);
        setFocusable(false);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Ui.dp(c, 8));
        innerPaint.setStyle(Paint.Style.STROKE);
        innerPaint.setStrokeWidth(Ui.dp(c, 2.5f));
        setVisibility(GONE);
    }

    void play() {
        if (anim != null) anim.cancel();
        setVisibility(VISIBLE);
        progress = 0f;
        anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(460);
        anim.setInterpolator(new DecelerateInterpolator());
        anim.addUpdateListener(a -> {
            progress = (Float) a.getAnimatedValue();
            invalidate();
        });
        anim.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator a) {
                setVisibility(GONE);
                anim = null;
            }
        });
        anim.start();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w > 0 && h > 0) {
            LinearGradient lg = new LinearGradient(0, 0, w, h,
                    Ui.GLOW_COLORS, null, Shader.TileMode.CLAMP);
            paint.setShader(lg);
            innerPaint.setShader(lg);
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (getWidth() <= 0 || getHeight() <= 0) return;
        float fade = progress < 0.35f ? (progress / 0.35f) : (1f - (progress - 0.35f) / 0.65f);
        fade = Math.max(0f, Math.min(1f, fade));
        paint.setAlpha(Math.round(115 * fade));
        innerPaint.setAlpha(Math.round(230 * fade));
        float inset = Ui.dp(getContext(), 2) + (1f - fade) * Ui.dp(getContext(), 3);
        rect.set(inset, inset, getWidth() - inset, getHeight() - inset);
        float r = Ui.dp(getContext(), 28);
        canvas.drawRoundRect(rect, r, r, paint);
        canvas.drawRoundRect(rect, r, r, innerPaint);
    }

    @Override
    protected void onDetachedFromWindow() {
        if (anim != null) {
            anim.cancel();
            anim = null;
        }
        super.onDetachedFromWindow();
    }
}
