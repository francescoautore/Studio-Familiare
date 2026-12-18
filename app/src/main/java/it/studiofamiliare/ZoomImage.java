package it.studiofamiliare;

import android.content.Context;
import android.graphics.Matrix;
import android.graphics.drawable.Drawable;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.widget.ImageView;

final class ZoomImage extends ImageView {
    private final Matrix transform = new Matrix();
    private final ScaleGestureDetector pinch;
    private final GestureDetector gestures;
    private float scale;
    private float minScale;
    private float x;
    private float y;

    ZoomImage(Context context) {
        super(context);
        setScaleType(ScaleType.MATRIX);
        setClickable(true);
        pinch = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector detector) {
                zoom(detector.getScaleFactor(), detector.getFocusX(), detector.getFocusY());
                return true;
            }
        });
        gestures = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent event) { return true; }

            @Override public boolean onDoubleTap(MotionEvent event) {
                toggleZoom(event.getX(), event.getY());
                return true;
            }

            @Override public boolean onScroll(MotionEvent down, MotionEvent move, float dx, float dy) {
                if (!pinch.isInProgress() && move.getPointerCount() == 1) {
                    x -= dx;
                    y -= dy;
                    position();
                }
                return true;
            }

            @Override public boolean onSingleTapConfirmed(MotionEvent event) { return performClick(); }
        });
    }

    @Override public boolean performClick() {
        super.performClick();
        toggleZoom(getWidth() / 2f, getHeight() / 2f);
        return true;
    }

    @Override public void setImageDrawable(Drawable drawable) {
        super.setImageDrawable(drawable);
        if (transform != null) reset();
    }

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        reset();
    }

    // The gesture detector calls performClick on confirmed taps.
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    @Override public boolean onTouchEvent(MotionEvent event) {
        pinch.onTouchEvent(event);
        gestures.onTouchEvent(event);
        return true;
    }

    private void reset() {
        Drawable image = getDrawable();
        if (image == null || getWidth() == 0 || getHeight() == 0) return;
        minScale = Math.min((float) getWidth() / image.getIntrinsicWidth(),
                (float) getHeight() / image.getIntrinsicHeight());
        scale = minScale;
        x = 0;
        y = 0;
        position();
    }

    private void toggleZoom(float focusX, float focusY) {
        if (scale > minScale * 1.1f) reset();
        else zoom(2.5f, focusX, focusY);
    }

    private void zoom(float factor, float focusX, float focusY) {
        if (scale <= 0) return;
        float next = Math.max(minScale, Math.min(minScale * 6f, scale * factor));
        float ratio = next / scale;
        x = focusX - (focusX - x) * ratio;
        y = focusY - (focusY - y) * ratio;
        scale = next;
        position();
    }

    private void position() {
        Drawable image = getDrawable();
        if (image == null) return;
        x = fitOffset(x, getWidth(), image.getIntrinsicWidth() * scale);
        y = fitOffset(y, getHeight(), image.getIntrinsicHeight() * scale);
        transform.setScale(scale, scale);
        transform.postTranslate(x, y);
        setImageMatrix(transform);
    }

    private static float fitOffset(float offset, int viewport, float imageSize) {
        if (imageSize <= viewport) return (viewport - imageSize) / 2f;
        return Math.max(viewport - imageSize, Math.min(0, offset));
    }
}
