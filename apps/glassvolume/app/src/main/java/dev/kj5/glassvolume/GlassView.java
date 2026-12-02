package dev.kj5.glassvolume;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

/**
 * The pill itself: a translucent rounded slab with a specular top edge, a frosted track and a
 * glowing knob - the "liquid glass" look, drawn entirely with Canvas primitives so there are
 * no resources, no drawables and nothing that can fail to inflate.
 */
public class GlassView extends View {

    public interface OnFractionChange {
        void onFraction(float fraction);
    }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Path glyph = new Path();
    private final float d;

    private Shader bodyShader;
    private Shader sheenShader;

    private float shown = 0.5f;
    private boolean dragging;
    private ValueAnimator animator;
    private OnFractionChange callback;

    public GlassView(Context context) {
        super(context);
        d = context.getResources().getDisplayMetrics().density;
        setClickable(true);
        setFocusable(false);
    }

    private float dp(float value) {
        return value * d;
    }

    public void setCallback(OnFractionChange cb) {
        callback = cb;
    }

    /** Sets the displayed fill; while dragging the value follows the finger with no easing. */
    public void setFraction(float fraction) {
        float f = Math.max(0f, Math.min(1f, fraction));
        if (dragging) {
            if (animator != null) {
                animator.cancel();
                animator = null;
            }
            shown = f;
            invalidate();
            return;
        }
        if (animator != null) {
            animator.cancel();
        }
        animator = ValueAnimator.ofFloat(shown, f);
        animator.setDuration(240L);
        animator.setInterpolator(new DecelerateInterpolator(1.8f));
        animator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                Object value = animation.getAnimatedValue();
                if (value instanceof Float) {
                    shown = (Float) value;
                    invalidate();
                }
            }
        });
        animator.start();
    }

    /** Sets the fill with no easing - used the moment the pill appears. */
    public void setFractionImmediate(float fraction) {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
        shown = Math.max(0f, Math.min(1f, fraction));
        invalidate();
    }

    private float trackLeft() {
        return dp(58f);
    }

    private float trackRight() {
        return Math.max(trackLeft() + dp(24f), getWidth() - dp(26f));
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w <= 0 || h <= 0) {
            bodyShader = null;
            sheenShader = null;
            return;
        }
        bodyShader = new LinearGradient(0f, 0f, 0f, h,
                new int[]{0x66FFFFFF, 0x1FFFFFFF}, null, Shader.TileMode.CLAMP);
        sheenShader = new LinearGradient(0f, 0f, w * 0.62f, h * 0.62f,
                new int[]{0x4DFFFFFF, 0x00FFFFFF}, null, Shader.TileMode.CLAMP);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0 || bodyShader == null) {
            return;
        }
        float radius = h / 2f;

        // soft halo under the slab
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(null);
        paint.setColor(0x14FFFFFF);
        rect.set(dp(2f), dp(3f), w - dp(2f), h + dp(3f));
        canvas.drawRoundRect(rect, radius, radius, paint);

        // glass body
        rect.set(0f, 0f, w, h);
        paint.setShader(bodyShader);
        canvas.drawRoundRect(rect, radius, radius, paint);

        // specular sheen across the upper half
        paint.setShader(sheenShader);
        float sheenInset = dp(2f);
        rect.set(sheenInset, sheenInset, w - sheenInset, h * 0.62f);
        canvas.drawRoundRect(rect, radius, radius, paint);
        paint.setShader(null);

        // 1 dp rim
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1.1f));
        paint.setColor(0x59FFFFFF);
        float rim = dp(0.7f);
        rect.set(rim, rim, w - rim, h - rim);
        canvas.drawRoundRect(rect, radius, radius, paint);
        paint.setStyle(Paint.Style.FILL);

        drawSpeaker(canvas, dp(30f), h / 2f, dp(9f));

        float trackHeight = dp(7f);
        float left = trackLeft();
        float right = trackRight();
        float centerY = h / 2f;
        float trackRadius = trackHeight / 2f;

        rect.set(left, centerY - trackRadius, right, centerY + trackRadius);
        paint.setShader(null);
        paint.setColor(0x33FFFFFF);
        canvas.drawRoundRect(rect, trackRadius, trackRadius, paint);

        float fillWidth = (right - left) * shown;
        if (fillWidth > 0.75f) {
            float end = left + Math.max(fillWidth, trackHeight);
            rect.set(left, centerY - trackRadius, end, centerY + trackRadius);
            paint.setShader(new LinearGradient(left, 0f, end, 0f,
                    0xFFFFFFFF, 0xB3CDE9FF, Shader.TileMode.CLAMP));
            canvas.drawRoundRect(rect, trackRadius, trackRadius, paint);
            paint.setShader(null);
        }

        float knobX = left + (right - left) * shown;
        paint.setShader(new RadialGradient(knobX, centerY, dp(14f),
                0x66FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
        canvas.drawCircle(knobX, centerY, dp(14f), paint);
        paint.setShader(null);
        paint.setColor(0xFFFFFFFF);
        canvas.drawCircle(knobX, centerY, dp(4.4f), paint);
        paint.setColor(0x66CDE9FF);
        canvas.drawCircle(knobX, centerY, dp(2.1f), paint);
    }

    private void drawSpeaker(Canvas canvas, float cx, float cy, float s) {
        glyph.reset();
        glyph.moveTo(cx - s * 0.95f, cy - s * 0.40f);
        glyph.lineTo(cx - s * 0.45f, cy - s * 0.40f);
        glyph.lineTo(cx + s * 0.18f, cy - s * 0.95f);
        glyph.lineTo(cx + s * 0.18f, cy + s * 0.95f);
        glyph.lineTo(cx - s * 0.45f, cy + s * 0.40f);
        glyph.lineTo(cx - s * 0.95f, cy + s * 0.40f);
        glyph.close();

        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xF2FFFFFF);
        canvas.drawPath(glyph, paint);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1.5f));
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setColor(0xCCFFFFFF);
        float r1 = s * 1.05f;
        canvas.drawArc(cx - r1, cy - r1, cx + r1, cy + r1, -50f, 100f, false, paint);
        float r2 = s * 1.60f;
        paint.setColor(0x66FFFFFF);
        canvas.drawArc(cx - r2, cy - r2, cx + r2, cy + r2, -45f, 90f, false, paint);
        paint.setStrokeCap(Paint.Cap.BUTT);
        paint.setStyle(Paint.Style.FILL);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        float span = Math.max(1f, trackRight() - trackLeft());
        float fraction = (event.getX() - trackLeft()) / span;
        fraction = Math.max(0f, Math.min(1f, fraction));

        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                dragging = true;
                setFraction(fraction);
                if (callback != null) {
                    callback.onFraction(fraction);
                }
                return true;
            case MotionEvent.ACTION_MOVE:
                if (dragging) {
                    setFraction(fraction);
                    if (callback != null) {
                        callback.onFraction(fraction);
                    }
                }
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                dragging = false;
                return true;
            default:
                return super.onTouchEvent(event);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
        super.onDetachedFromWindow();
    }
}
