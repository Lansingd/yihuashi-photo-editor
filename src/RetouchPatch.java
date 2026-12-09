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
        bounds.inset(-diameter, -diameter);
        if (!bounds.intersect(0, 0, original.getWidth(), original.getHeight())) return null;
        Rect area = new Rect();
        bounds.roundOut(area);
        float scale = Math.min(1, (float) Math.sqrt(220000.0 / ((long) area.width() * area.height())));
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
            for (RetouchPatch patch : previous) patch.draw(canvas, paint);
            int[] source = new int[count];
            sample.getPixels(source, 0, width, 0, 0, width, height);
            sample.eraseColor(Color.TRANSPARENT);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setStrokeWidth(diameter);
            paint.setMaskFilter(new BlurMaskFilter(Math.max(1, diameter * .075f), BlurMaskFilter.Blur.SOLID));
            canvas.drawPath(stroke, paint);
            int[] mask = new int[count];
            sample.getPixels(mask, 0, width, 0, 0, width, height);
            return new RetouchPatch(inpaint(source, mask, width, height), new RectF(area));
        } finally {
            sample.recycle();
        }
    }

    private static Bitmap inpaint(int[] source, int[] mask, int width, int height) {
        float[][] totals = new float[4][source.length];
        for (int row = 0; row < height; row++) {
            accumulate(source, mask, totals, row * width, 1, width);
            accumulate(source, mask, totals, row * width + width - 1, -1, width);
        }
        for (int col = 0; col < width; col++) {
            accumulate(source, mask, totals, col, width, height);
            accumulate(source, mask, totals, col + (height - 1) * width, -width, height);
        }
        for (int i = 0; i < mask.length; i++) {
            float weight = totals[3][i];
            mask[i] = weight == 0 ? 0 : Color.argb(Color.alpha(mask[i]),
                    Math.round(totals[0][i] / weight), Math.round(totals[1][i] / weight),
                    Math.round(totals[2][i] / weight));
        }
        return Bitmap.createBitmap(mask, width, height, Bitmap.Config.ARGB_8888);
    }

    private static void accumulate(int[] source, int[] mask, float[][] totals, int start, int step, int length) {
        int reference = -1;
        for (int pixel = start, distance = 1, i = 0; i < length; i++, pixel += step, distance++) {
            if (Color.alpha(mask[pixel]) == 0) {
                reference = pixel;
                distance = 0;
            } else if (reference >= 0) {
                float weight = 1f / (distance + 2);
                totals[0][pixel] += Color.red(source[reference]) * weight;
                totals[1][pixel] += Color.green(source[reference]) * weight;
                totals[2][pixel] += Color.blue(source[reference]) * weight;
                totals[3][pixel] += weight;
            }
        }
    }
}
