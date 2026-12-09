package com.yihuashi.pic;

import android.graphics.Bitmap;
import android.graphics.Matrix;

final class PaperCorrection {
    private static final float[] FULL = {0, 0, 1, 0, 1, 1, 0, 1};
    private final float[] corners;

    PaperCorrection() { this(FULL); }

    private PaperCorrection(float[] corners) { this.corners = corners; }

    static PaperCorrection fromDetectedCorners(float[] corners) {
        return corners != null && valid(corners) ? new PaperCorrection(corners.clone()) : null;
    }

    float x(int index) { return corners[index * 2]; }
    float y(int index) { return corners[index * 2 + 1]; }

    PaperCorrection move(int index, float x, float y) {
        float[] next = corners.clone();
        next[index * 2] = PhotoEdit.clamp(x, 0, 1);
        next[index * 2 + 1] = PhotoEdit.clamp(y, 0, 1);
        return valid(next) ? new PaperCorrection(next) : this;
    }

    private static boolean valid(float[] corners) {
        // A projective transform needs a convex, non-degenerate quadrilateral.
        for (int i = 0; i < 4; i++) {
            int a = i * 2, b = (a + 2) % 8, c = (a + 4) % 8;
            if (!(corners[a] >= 0 && corners[a] <= 1 && corners[a + 1] >= 0 && corners[a + 1] <= 1)) return false;
            float cross = (corners[b] - corners[a]) * (corners[c + 1] - corners[b + 1])
                    - (corners[b + 1] - corners[a + 1]) * (corners[c] - corners[b]);
            if (cross < .012f) return false;
        }
        return true;
    }

    int width(Bitmap photo) { return length(photo, 0, 1, 3, 2); }
    int height(Bitmap photo) { return length(photo, 0, 3, 1, 2); }

    private int length(Bitmap photo, int a, int b, int c, int d) {
        double first = Math.hypot((x(b) - x(a)) * photo.getWidth(), (y(b) - y(a)) * photo.getHeight());
        double second = Math.hypot((x(d) - x(c)) * photo.getWidth(), (y(d) - y(c)) * photo.getHeight());
        int limit = Math.max(photo.getWidth(), photo.getHeight());
        return Math.max(1, Math.min(limit, (int) Math.round((first + second) / 2)));
    }

    Matrix transform(Bitmap photo, int width, int height) {
        float[] source = new float[8];
        for (int i = 0; i < 4; i++) {
            source[i * 2] = x(i) * photo.getWidth();
            source[i * 2 + 1] = y(i) * photo.getHeight();
        }
        Matrix matrix = new Matrix();
        matrix.setPolyToPoly(source, 0, new float[]{0, 0, width, 0, width, height, 0, height}, 0, 4);
        return matrix;
    }
}
