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
 * The pill itself: an iOS-style vertical capsule of liquid glass - frosted body, rim light,
 * a thin sunken track, a bright white fill growing from the bottom, a glowing front edge and
 * a speaker glyph that grows with the level (crossed out when muted).
 *
 * Everything is Canvas primitives, so the APK carries no resources, no drawables and nothing
 * that can fail to inflate on a themed or modified ROM.
 */
public class GlassView extends View {

    public interface OnFractionChange {
        void onFraction(float fraction);
    }

    /** Room left inside the window for the soft halo around the capsule. */
    private static final float PAD_DP = 7f;
    private static final float TRACK_W_DP = 6.5f;
    private static final float TRACK_TOP_DP = 22f;
    private static final float GLYPH_ZONE_DP = 44f;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF capsule = new RectF();
    private final RectF track = new RectF();
    private final RectF shape = new RectF();
    private final Path glyph = new Path();
    private final float d;

    private Shader bodyShader;
    private Shader sheenShader;
    private Shader rimShader;
    private Shader glowShader;
    private float glowAt = -1f;

    private float shown = 0.5f;
    private boolean dragging;
    private ValueAnimator animator;
    private OnFractionChange callback;

    public GlassView(Context context) {
        super(context);
        d = context.getResources().getDisplayMetrics().density;
        setClickable(true);
        setFocusable(false);
        rimPaint.setStyle(Paint.Style.STROKE);
        rimPaint.setStrokeWidth(dp(1f));
    }

    private float dp(float value) {
        return value * d;
    }

    public void setCallback(OnFractionChange cb) {
        callback = cb;
    }

    // ------------------------------------------------------------------ the fraction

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

    // ------------------------------------------------------------------ geometry

    private void measure() {
        float pad = dp(PAD_DP);
        capsule.set(pad, pad, getWidth() - pad, getHeight() - pad);
        if (capsule.width() <= 0f || capsule.height() <= 0f) {
            return;
        }
        float cx = capsule.centerX();
        float half = dp(TRACK_W_DP) / 2f;
        float top = capsule.top + dp(TRACK_TOP_DP);
        float bottom = capsule.bottom - dp(GLYPH_ZONE_DP);
        if (bottom - top < dp(40f)) {
            bottom = capsule.bottom - dp(GLYPH_ZONE_DP) * 0.6f;
        }
        track.set(cx - half, top, cx + half, bottom);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        buildShaders();
    }

    private void buildShaders() {
        bodyShader = null;
        sheenShader = null;
        rimShader = null;
        glowShader = null;
        glowAt = -1f;
        if (getWidth() <= 0 || getHeight() <= 0) {
            return;
        }
        measure();
        if (capsule.width() <= 0f) {
            return;
        }
        bodyShader = new LinearGradient(0f, capsule.top, 0f, capsule.bottom,
                new int[]{0x8AFFFFFF, 0x4DFFFFFF, 0x2BFFFFFF},
                new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP);
        sheenShader = new LinearGradient(capsule.left, capsule.top,
                capsule.left + capsule.width() * 0.9f, capsule.top + capsule.height() * 0.5f,
                new int[]{0x33FFFFFF, 0x00FFFFFF}, null, Shader.TileMode.CLAMP);
        rimShader = new LinearGradient(0f, capsule.top, 0f, capsule.bottom,
                new int[]{0xB8FFFFFF, 0x59FFFFFF, 0x1FFFFFFF},
                new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP);
    }

    // ------------------------------------------------------------------ drawing

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (getWidth() <= 0 || getHeight() <= 0) {
            return;
        }
        measure();
        if (bodyShader == null || track.height() <= 0f) {
            buildShaders();
            if (bodyShader == null) {
                return;
            }
        }
        float radius = capsule.width() / 2f;

        // soft halo: the glass sits on the screen instead of floating on it
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        for (int i = 4; i >= 1; i--) {
            float grow = dp(0.85f) * i;
            paint.setColor(i >= 3 ? 0x0D000000 : (i == 2 ? 0x12000000 : 0x17000000));
            shape.set(capsule.left - grow, capsule.top - grow,
                    capsule.right + grow, capsule.bottom + grow);
            canvas.drawRoundRect(shape, radius + grow, radius + grow, paint);
        }

        // the glass body: brighter at the top, almost clear at the bottom
        paint.setShader(bodyShader);
        canvas.drawRoundRect(capsule, radius, radius, paint);

        // specular sheen running across the upper half
        paint.setShader(sheenShader);
        canvas.drawRoundRect(capsule, radius, radius, paint);
        paint.setShader(null);

        // 1 dp rim, lit from the top and fading into nothing at the bottom
        rimPaint.setShader(rimShader);
        float inset = dp(0.6f);
        shape.set(capsule.left + inset, capsule.top + inset,
                capsule.right - inset, capsule.bottom - inset);
        canvas.drawRoundRect(shape, radius - inset, radius - inset, rimPaint);
        rimPaint.setShader(null);

        drawTrack(canvas);
        drawFill(canvas);
        drawGlyph(canvas);
    }

    private void drawTrack(Canvas canvas) {
        float r = track.width() / 2f;
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0x2BFFFFFF);
        canvas.drawRoundRect(track, r, r, paint);
        // a shade on the far side of the groove, so the track reads as sunken
        paint.setShader(new LinearGradient(track.left, 0f, track.right, 0f,
                new int[]{0x0A000000, 0x00000000, 0x14000000}, null, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(track, r, r, paint);
        paint.setShader(null);
    }

    private void drawFill(Canvas canvas) {
        float knobY = track.bottom - (track.bottom - track.top) * shown;
        float r = track.width() / 2f;

        if (shown > 0.002f) {
            shape.set(track.left, knobY, track.right, track.bottom);
            float fr = Math.min(r, shape.height() / 2f);
            paint.setShader(new LinearGradient(0f, shape.top, 0f, shape.bottom,
                    new int[]{0xFFFFFFFF, 0xF2F7FCFF, 0xD9E6F0FF}, null,
                    Shader.TileMode.CLAMP));
            canvas.drawRoundRect(shape, fr, fr, paint);
            paint.setShader(null);
        }

        // the light the front of the fill throws into the empty track
        if (glowShader == null || Math.abs(glowAt - knobY) > 0.5f) {
            glowShader = new RadialGradient(track.centerX(), knobY, dp(16f),
                    new int[]{0x59FFFFFF, 0x14FFFFFF, 0x00FFFFFF},
                    new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
            glowAt = knobY;
        }
        paint.setShader(glowShader);
        canvas.drawCircle(track.centerX(), knobY, dp(16f), paint);
        paint.setShader(null);

        // the bright front edge of the fill
        float barW = dp(15f);
        float barH = Math.max(dp(3f), track.width() * 0.62f);
        shape.set(track.centerX() - barW / 2f, knobY - barH / 2f,
                track.centerX() + barW / 2f, knobY + barH / 2f);
        paint.setColor(0xFFFFFFFF);
        canvas.drawRoundRect(shape, barH / 2f, barH / 2f, paint);
    }

    private void drawGlyph(Canvas canvas) {
        float cx = track.centerX();
        float cy = (track.bottom + capsule.bottom) / 2f;
        drawSpeaker(canvas, cx, cy, dp(7.5f), shown <= 0.002f);
    }

    private void drawSpeaker(Canvas canvas, float cx, float cy, float s, boolean muted) {
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(muted ? 0xA6FFFFFF : 0xE6FFFFFF);
        glyph.reset();
        glyph.moveTo(cx - s * 0.95f, cy - s * 0.36f);
        glyph.lineTo(cx - s * 0.42f, cy - s * 0.36f);
        glyph.lineTo(cx + s * 0.16f, cy - s * 0.90f);
        glyph.lineTo(cx + s * 0.16f, cy + s * 0.90f);
        glyph.lineTo(cx - s * 0.42f, cy + s * 0.36f);
        glyph.lineTo(cx - s * 0.95f, cy + s * 0.36f);
        glyph.close();
        canvas.drawPath(glyph, paint);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1.3f));
        paint.setStrokeCap(Paint.Cap.ROUND);
        if (muted) {
            paint.setColor(0xCCFFFFFF);
            canvas.drawLine(cx + s * 0.5f, cy - s * 0.5f, cx + s * 1.4f, cy + s * 0.5f, paint);
            canvas.drawLine(cx + s * 1.4f, cy - s * 0.5f, cx + s * 0.5f, cy + s * 0.5f, paint);
        } else {
            if (shown > 0.16f) {
                paint.setColor(0xE6FFFFFF);
                float r1 = s * 1.05f;
                canvas.drawArc(cx - r1, cy - r1, cx + r1, cy + r1, -52f, 104f, false, paint);
            }
            if (shown > 0.55f) {
                paint.setColor(0x8CFFFFFF);
                float r2 = s * 1.60f;
                canvas.drawArc(cx - r2, cy - r2, cx + r2, cy + r2, -48f, 96f, false, paint);
            }
        }
        paint.setStrokeCap(Paint.Cap.BUTT);
        paint.setStyle(Paint.Style.FILL);
    }

    // ------------------------------------------------------------------ dragging (vertical)

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        float span = Math.max(1f, track.bottom - track.top);
        float fraction = (track.bottom - event.getY()) / span;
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
