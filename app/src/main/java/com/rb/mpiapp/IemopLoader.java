package com.rb.mpiapp;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.RectF;
import android.view.View;

/**
 * Loading animation built from the IEMOP mark: the diamond logo gently "breathes" while a
 * navy light travels around a diamond outline that matches the logo's shape.
 */
final class IemopLoader extends View {

    private static final int NAVY = 0xFF0F4271;
    private static final long LAP_MS = 1600;     // one trip around the diamond
    private static final long BREATH_MS = 2400;  // one breath of the logo

    private final Bitmap mark;
    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint light = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint img = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Path diamond = new Path();
    private final Path seg = new Path();
    private final RectF dst = new RectF();
    private PathMeasure measure;
    private final long start = System.currentTimeMillis();

    IemopLoader(Context c) {
        super(c);
        mark = BitmapFactory.decodeResource(c.getResources(), R.drawable.iemop_mark);
        float d = c.getResources().getDisplayMetrics().density;
        track.setStyle(Paint.Style.STROKE);
        track.setStrokeWidth(3 * d);
        track.setStrokeJoin(Paint.Join.ROUND);
        track.setColor(0x1F0F4271);
        light.setStyle(Paint.Style.STROKE);
        light.setStrokeWidth(3.5f * d);
        light.setStrokeCap(Paint.Cap.ROUND);
        light.setStrokeJoin(Paint.Join.ROUND);
        light.setColor(NAVY);
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        float cx = w / 2f, cy = h / 2f, r = Math.min(w, h) / 2f - track.getStrokeWidth() * 2;
        diamond.reset();
        diamond.moveTo(cx, cy - r);
        diamond.lineTo(cx + r, cy);
        diamond.lineTo(cx, cy + r);
        diamond.lineTo(cx - r, cy);
        diamond.close();
        measure = new PathMeasure(diamond, true);
    }

    @Override
    protected void onDraw(Canvas c) {
        long t = System.currentTimeMillis() - start;
        float w = getWidth(), h = getHeight();

        // diamond track with a light running around it
        c.drawPath(diamond, track);
        if (measure != null) {
            float len = measure.getLength();
            float head = (t % LAP_MS) / (float) LAP_MS * len;
            float tail = len * 0.28f;
            seg.reset();
            float from = head - tail;
            if (from >= 0) {
                measure.getSegment(from, head, seg, true);
            } else {
                measure.getSegment(len + from, len, seg, true);
                measure.getSegment(0, head, seg, true);
            }
            c.drawPath(seg, light);
        }

        // the logo breathing in the middle
        if (mark != null) {
            double phase = (t % BREATH_MS) / (double) BREATH_MS * 2 * Math.PI;
            float scale = 0.90f + 0.06f * (float) ((1 - Math.cos(phase)) / 2);
            int alpha = (int) (170 + 85 * (1 - Math.cos(phase)) / 2);
            float size = Math.min(w, h) * 0.52f * scale;
            dst.set(w / 2 - size / 2, h / 2 - size / 2, w / 2 + size / 2, h / 2 + size / 2);
            img.setAlpha(alpha);
            c.drawBitmap(mark, null, dst, img);
        }

        if (getVisibility() == VISIBLE && isShown()) postInvalidateOnAnimation();
    }

    @Override
    protected void onVisibilityChanged(View v, int visibility) {
        super.onVisibilityChanged(v, visibility);
        if (visibility == VISIBLE) postInvalidateOnAnimation();
    }
}
