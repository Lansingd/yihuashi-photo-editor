package com.yihuashi.pic;

import android.graphics.*;
import java.util.List;

final class RetouchPatch {
    private final Bitmap pixels;
    private final RectF bounds;

    private RetouchPatch(Bitmap pixels, RectF bounds) {
        this.pixels = pixels;
        this.bounds = bounds;
    }

    void draw(Canvas canvas, Paint paint) { canvas.drawBitmap(pixels, null, bounds, paint); }

    static RetouchPatch fill(Bitmap original, List<RetouchPatch> previous, Path stroke, float diameter) {
        RectF bounds = new RectF();
        stroke.computeBounds(bounds, true);
        // Include paper outside the mask as the source for the replacement pixels.
        bounds.inset(-diameter * 3, -diameter * 3);
        if (!bounds.intersect(0, 0, original.getWidth(), original.getHeight())) return null;
        Rect area = new Rect();
        bounds.roundOut(area);
        float scale = Math.min(Math.min(1, 110 / diameter),
                (float) Math.sqrt(260000.0 / ((long) area.width() * area.height())));
        int width = Math.max(1, Math.round(area.width() * scale));
        int height = Math.max(1, Math.round(area.height() * scale));
        int count = width * height;
        Bitmap sample = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        try {
            Canvas canvas = new Canvas(sample);
            canvas.scale(width / (float) area.width(), height / (float) area.height());
            canvas.translate(-area.left, -area.top);
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            canvas.drawBitmap(original, null, new Rect(0, 0, original.getWidth(), original.getHeight()), paint);
            int[] donors = new int[count];
            sample.getPixels(donors, 0, width, 0, 0, width, height);
            for (RetouchPatch patch : previous) patch.draw(canvas, paint);
            int[] context = new int[count];
            sample.getPixels(context, 0, width, 0, 0, width, height);
            int[] repaired = new int[count];
            if (!previous.isEmpty()) {
                sample.eraseColor(Color.TRANSPARENT);
                for (RetouchPatch patch : previous) patch.draw(canvas, paint);
                sample.getPixels(repaired, 0, width, 0, 0, width, height);
            }
            sample.eraseColor(Color.TRANSPARENT);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setStrokeWidth(diameter);
            paint.setMaskFilter(new BlurMaskFilter(Math.max(1, diameter * .065f), BlurMaskFilter.Blur.SOLID));
            canvas.drawPath(stroke, paint);
            int[] mask = new int[count];
            sample.getPixels(mask, 0, width, 0, 0, width, height);
            int[] output = TextureInpaint.fill(donors, context, mask, repaired, width, height,
                    diameter * (width / (float) area.width()));
            for (int pixel : output) {
                if (pixel >>> 24 != 0) {
                    return new RetouchPatch(Bitmap.createBitmap(output, width, height, Bitmap.Config.ARGB_8888), new RectF(area));
                }
            }
            return null;
        } finally {
            sample.recycle();
        }
    }

}
