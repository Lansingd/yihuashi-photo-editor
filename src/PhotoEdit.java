package com.yihuashi.pic;

import android.graphics.*;
import java.util.ArrayList;
import java.util.List;

final class PhotoEdit {
    static final int BLACK_FRAME = 1, ROUND_FRAME = 8;
    static final String[] FRAMES = {
        "无边框", "黑框白卡纸", "白框", "胡桃木", "浅橡木", "细黑框", "暖白留边", "拍立得", "黑框圆窗"
    };
    static final int[] TEXT_COLORS = {
        Color.WHITE, 0xff202020, 0xff635043, 0xffa32a23, 0xffdca743
    };
    static final String[] FONT_NAMES = {
        "系统黑体", "思源宋体", "马善政楷书", "志莽行书", "站酷小薇", "站酷庆科黄油",
        "Lato", "Playball", "Lobster"
    };
    static final String[] FONT_FILES = {
        "", "serif", "mashan", "zhimang", "xiaowei", "huangyou", "lato", "playball", "lobster"
    };
    private static final int[] SHADOW_COLORS = {0x460f0c08, 0x2c0f0c08, 0x0f0f0c08, 0x000f0c08};
    private static final float[] SHADOW_STOPS = {0, .32f, .66f, 1};
    private static final int[] WOOD = {0xff241f1b, 0xff212222, 0xffe6e1d5, 0xff664634, 0xffb59264, 0xff282725};

    int quarterTurns;
    float angle;
    PaperCorrection correction;
    private GeometryStep geometry;
    final List<RetouchPatch> retouches = new ArrayList<>();
    final RectF crop = new RectF(0, 0, 1, 1);
    int exposure, brightness, contrast, saturation, warmth;
    int frame;
    int frameWidth = 100;
    static final int MIN_CIRCLE_ZOOM = 90, MAX_CIRCLE_ZOOM = 300;
    int circleZoom = 100;
    float circleX = .5f, circleY = .5f;
    String caption = "";
    int font;
    int textColor;
    int textSize = 5;
    float textX = .80f, textY = .969f;

    PhotoEdit copy() {
        var copy = new PhotoEdit();
        copy.quarterTurns = quarterTurns;
        copy.angle = angle;
        copy.correction = correction;
        copy.geometry = geometry;
        copy.retouches.addAll(retouches);
        copy.crop.set(crop);
        copy.exposure = exposure;
        copy.brightness = brightness;
        copy.contrast = contrast;
        copy.saturation = saturation;
        copy.warmth = warmth;
        copy.frame = frame;
        copy.frameWidth = frameWidth;
        copy.circleZoom = circleZoom;
        copy.circleX = circleX;
        copy.circleY = circleY;
        copy.caption = caption;
        copy.font = font;
        copy.textColor = textColor;
        copy.textSize = textSize;
        copy.textX = textX;
        copy.textY = textY;
        return copy;
    }

    float inputWidth(Bitmap photo) { return geometry == null ? photo.getWidth() : geometry.width; }
    float inputHeight(Bitmap photo) { return geometry == null ? photo.getHeight() : geometry.height; }

    private float paperWidth(Bitmap photo) {
        return correction == null ? inputWidth(photo) : correction.width(inputWidth(photo), inputHeight(photo));
    }

    private float paperHeight(Bitmap photo) {
        return correction == null ? inputHeight(photo) : correction.height(inputWidth(photo), inputHeight(photo));
    }

    float width(Bitmap photo) { return quarterTurns % 2 == 0 ? paperWidth(photo) : paperHeight(photo); }
    float height(Bitmap photo) { return quarterTurns % 2 == 0 ? paperHeight(photo) : paperWidth(photo); }
    RectF photoRect(Bitmap photo) {
        float width = width(photo), height = height(photo);
        return new RectF(crop.left * width, crop.top * height, crop.right * width, crop.bottom * height);
    }
    RectF outputRect(Bitmap photo) {
        return outputRect(photoRect(photo));
    }

    private RectF outputRect(RectF picture) {
        float edge = edge(picture);
        float verticalBorder = frame == 7 ? 3.1f : frame == BLACK_FRAME || frame == ROUND_FRAME ? 2.8f : 2f;
        float side = Math.min(picture.width(), picture.height());
        float width = frame == ROUND_FRAME ? side : picture.width();
        float height = frame == ROUND_FRAME ? side : picture.height();
        return new RectF(0, 0, width + 2 * edge, height + edge * verticalBorder);
    }
    private float edge(RectF picture) {
        if (frame == 0) return 0;
        float ratio = frame == 5 ? .038f : frame == 7 ? .075f : .093f;
        return Math.min(picture.width(), picture.height()) * ratio * frameWidth / 100f;
    }

    private Matrix draftTransform(Bitmap photo) {
        float paperWidth = paperWidth(photo), paperHeight = paperHeight(photo);
        float width = paperWidth, height = paperHeight;
        if (quarterTurns % 2 != 0) {
            width = paperHeight;
            height = paperWidth;
        }
        double radians = Math.toRadians(angle);
        float sine = (float) Math.abs(Math.sin(radians));
        float cosine = (float) Math.abs(Math.cos(radians));
        float zoom = cosine + sine * Math.max(width / height, height / width);
        Matrix transform = new Matrix();
        transform.setTranslate(-paperWidth / 2f, -paperHeight / 2f);
        transform.postScale(zoom, zoom);
        transform.postRotate(quarterTurns * 90 + angle);
        transform.postTranslate(width / 2, height / 2);
        if (correction != null) {
            transform.preConcat(correction.transform(inputWidth(photo), inputHeight(photo), paperWidth, paperHeight));
        }
        return transform;
    }

    Matrix sourceTransform(Bitmap photo) {
        Matrix transform = draftTransform(photo);
        for (GeometryStep step = geometry; step != null; step = step.previous) {
            transform.preConcat(step.transform);
        }
        return transform;
    }

    boolean hasDraftGeometry() {
        return quarterTurns != 0 || angle != 0 || correction != null || !crop.equals(new RectF(0, 0, 1, 1));
    }

    void applyGeometry(Bitmap photo) {
        RectF area = photoRect(photo);
        Matrix transform = draftTransform(photo);
        transform.postTranslate(-area.left, -area.top);
        geometry = new GeometryStep(geometry, transform, area.width(), area.height());
        quarterTurns = 0;
        angle = 0;
        correction = null;
        crop.set(0, 0, 1, 1);
    }

    private static final class GeometryStep {
        final GeometryStep previous;
        final Matrix transform;
        final float width, height;

        GeometryStep(GeometryStep previous, Matrix transform, float width, float height) {
            this.previous = previous;
            this.transform = transform;
            this.width = width;
            this.height = height;
        }
    }

    void drawInput(Canvas canvas, Bitmap photo, boolean applyTone, Paint paint) {
        canvas.save();
        // Clip each confirmed step in its own coordinates before drawing the original pixels.
        for (GeometryStep step = geometry; step != null; step = step.previous) {
            canvas.clipRect(0, 0, step.width, step.height);
            canvas.concat(step.transform);
        }
        paint.setColorFilter(applyTone ? tone() : null);
        canvas.drawBitmap(photo, null, new Rect(0, 0, photo.getWidth(), photo.getHeight()), paint);
        for (RetouchPatch patch : retouches) patch.draw(canvas, paint);
        canvas.restore();
    }

    void image(Canvas canvas, Bitmap photo, boolean applyTone, Paint image) {
        if (!hasDraftGeometry()) {
            drawInput(canvas, photo, applyTone, image);
            return;
        }
        canvas.save();
        canvas.clipRect(0, 0, width(photo), height(photo));
        canvas.concat(draftTransform(photo));
        drawInput(canvas, photo, applyTone, image);
        canvas.restore();
    }

    private ColorMatrixColorFilter tone() {
        if (exposure == 0 && brightness == 0 && contrast == 0 && saturation == 0 && warmth == 0) return null;
        float light = (float) Math.pow(2, exposure / 65f);
        float slope = 1 + contrast / 145f;
        float shift = brightness * 1.12f + 127.5f * (1 - slope);
        float temperature = warmth * .52f;
        float gain = light * slope;
        ColorMatrix matrix = new ColorMatrix();
        matrix.setSaturation(1 + saturation / 100f);
        matrix.postConcat(new ColorMatrix(new float[] {
            gain, 0, 0, 0, shift + temperature,
            0, gain, 0, 0, shift + temperature * .15f,
            0, 0, gain, 0, shift - temperature,
            0, 0, 0, 1, 0
        }));
        return new ColorMatrixColorFilter(matrix);
    }

    void render(Canvas canvas, Bitmap photo, Typeface typeface, boolean applyTone) {
        RectF crop = photoRect(photo);
        RectF output = outputRect(crop);
        float border = edge(crop);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        float side = Math.min(crop.width(), crop.height());
        RectF hole = new RectF(border, border, border + (frame == ROUND_FRAME ? side : crop.width()),
                border + (frame == ROUND_FRAME ? side : crop.height()));
        drawFrame(canvas, output, hole, border, paint);
        canvas.save();
        canvas.clipRect(hole);
        if (frame == ROUND_FRAME) {
            canvas.translate(hole.centerX(), hole.centerY());
            canvas.scale(circleScale(), circleScale());
            canvas.translate(-circleCenterX(crop), -circleCenterY(crop));
        } else {
            canvas.translate(hole.left - crop.left, hole.top - crop.top);
        }
        image(canvas, photo, applyTone, new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG));
        canvas.restore();
        if (frame == ROUND_FRAME) {
            Path mat = new Path();
            mat.setFillType(Path.FillType.EVEN_ODD);
            mat.addRect(hole, Path.Direction.CW);
            mat.addCircle(hole.centerX(), hole.centerY(), circleRadius(crop), Path.Direction.CW);
            paint.setColor(Color.WHITE);
            canvas.drawPath(mat, paint);
        }
        drawCaption(canvas, output, typeface, paint);
    }

    float circleRadius(RectF crop) { return Math.min(crop.width(), crop.height()) * .45f; }

    float circleScale() { return circleZoom / 100f; }

    float circleCenterX(RectF crop) {
        float radius = circleRadius(crop) / circleScale();
        return clamp(crop.left + crop.width() * circleX, crop.left + radius, crop.right - radius);
    }

    float circleCenterY(RectF crop) {
        float radius = circleRadius(crop) / circleScale();
        return clamp(crop.top + crop.height() * circleY, crop.top + radius, crop.bottom - radius);
    }

    private void drawFrame(Canvas canvas, RectF output, RectF picture, float border, Paint paint) {
        if (frame == 0) {
            canvas.drawColor(Color.WHITE);
            return;
        }
        paint.setShader(new LinearGradient(0, 0, output.width(), output.height(),
                0xfff2efe6, 0xffe1dcd1, Shader.TileMode.CLAMP));
        canvas.drawRect(output, paint);
        paint.setShader(null);
        if (frame == 6 || frame == 7) {
            paint.setColor(frame == 7 ? 0xfffcfbf8 : 0xfffaf6eb);
            canvas.drawRect(output, paint);
            return;
        }
        drawBackdropTexture(canvas, output, border, paint);
        float gutter = border * (frame == 5 ? .28f : .37f);
        RectF molding = new RectF(picture);
        molding.inset(-border + gutter, -border + gutter);
        drawShadow(canvas, molding, gutter, paint);
        int base = WOOD[frame == ROUND_FRAME ? BLACK_FRAME : frame];
        float rail = border * (frame == 5 ? .55f : .20f);
        RectF mat = new RectF(molding);
        mat.inset(rail, rail);
        paint.setColor(base);
        canvas.drawRect(molding, paint);
        bevel(canvas, molding, mat, paint,
                new int[]{shade(base, 24), shade(base, 5), shade(base, -14)},
                new int[]{shade(base, 7), shade(base, -9), shade(base, -19)},
                new int[]{shade(base, 17), shade(base, 1), shade(base, -13)},
                new int[]{shade(base, 9), shade(base, -8), shade(base, -18)});
        paint.setColor(0xfffcfbf7);
        canvas.drawRect(mat, paint);
        if (frame != 5) {
            bevel(canvas, mat, picture, paint,
                    new int[]{0xffa7a7a3, 0xffe5e4e0, 0xfff1f1ee},
                    new int[]{0xffb9b8b2, 0xffecebe7, 0xfffbfaf8},
                    new int[]{0xffa19f99, 0xffd2d1cb, 0xffe5e4df},
                    new int[]{0xffb1afa9, 0xffe5e4e0, 0xfff7f6f2});
            RectF lip = new RectF(picture);
            lip.inset(-border * .013f, -border * .013f);
            paint.setColor(0x82ffffff);
            canvas.drawRect(lip, paint);
        }
    }

    private static void drawBackdropTexture(Canvas canvas, RectF output, float border, Paint paint) {
        float pitch = Math.max(.55f, border / 150f);
        BitmapShader texture = new BitmapShader(BackdropTexture.BITMAP, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
        Matrix scale = new Matrix();
        scale.setScale(pitch, pitch);
        texture.setLocalMatrix(scale);
        paint.setColor(Color.WHITE);
        paint.setFilterBitmap(true);
        paint.setShader(texture);
        canvas.drawRect(output, paint);
        paint.setShader(null);
    }

    private static final class BackdropTexture {
        static final Bitmap BITMAP = create();

        private static Bitmap create() {
            int size = 96;
            int[] pixels = new int[size * size];
            java.util.Random grain = new java.util.Random(9187);
            for (int y = 0; y < size; y++) {
                for (int x = 0; x < size; x++) {
                    double weave = Math.cos(Math.PI * (x + y) / 3) * Math.cos(Math.PI * (x - y) / 3);
                    int tone = (int) Math.round(weave * 9) + grain.nextInt(9) - 4;
                    pixels[y * size + x] = (Math.abs(tone) << 24) | (tone < 0 ? 0x524637 : 0xffffff);
                }
            }
            return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888);
        }
    }

    private static void drawShadow(Canvas canvas, RectF frame, float gutter, Paint paint) {
        RectF shadow = new RectF(frame);
        shadow.offset(gutter * .18f, gutter * .31f);
        float blur = gutter * .70f;
        paint.setColor(SHADOW_COLORS[0]);
        canvas.drawRect(shadow, paint);
        paint.setColor(Color.WHITE);
        for (int side : new int[]{-1, 1}) {
            float x = side < 0 ? shadow.left : shadow.right;
            float y = side < 0 ? shadow.top : shadow.bottom;
            paint.setShader(new LinearGradient(x, 0, x + side * blur, 0,
                    SHADOW_COLORS, SHADOW_STOPS, Shader.TileMode.CLAMP));
            canvas.drawRect(Math.min(x, x + side * blur), shadow.top,
                    Math.max(x, x + side * blur), shadow.bottom, paint);
            paint.setShader(new LinearGradient(0, y, 0, y + side * blur,
                    SHADOW_COLORS, SHADOW_STOPS, Shader.TileMode.CLAMP));
            canvas.drawRect(shadow.left, Math.min(y, y + side * blur),
                    shadow.right, Math.max(y, y + side * blur), paint);
            for (int vertical : new int[]{-1, 1}) {
                float cornerY = vertical < 0 ? shadow.top : shadow.bottom;
                paint.setShader(new RadialGradient(x, cornerY, blur,
                        SHADOW_COLORS, SHADOW_STOPS, Shader.TileMode.CLAMP));
                canvas.drawRect(Math.min(x, x + side * blur), Math.min(cornerY, cornerY + vertical * blur),
                        Math.max(x, x + side * blur), Math.max(cornerY, cornerY + vertical * blur), paint);
            }
        }
        paint.setShader(null);
    }

    private static int shade(int color, int amount) {
        return Color.rgb(Math.max(0, Math.min(255, Color.red(color) + amount)),
                Math.max(0, Math.min(255, Color.green(color) + amount)),
                Math.max(0, Math.min(255, Color.blue(color) + amount)));
    }

    private static void bevel(Canvas canvas, RectF outer, RectF inner, Paint paint,
            int[] top, int[] bottom, int[] left, int[] right) {
        paint.setColor(Color.WHITE);
        float[] stops = {0, .30f, 1};
        paint.setShader(new LinearGradient(0, outer.top, 0, inner.top, top, stops, Shader.TileMode.CLAMP));
        quad(canvas, paint, outer.left, outer.top, outer.right, outer.top, inner.right, inner.top, inner.left, inner.top);
        paint.setShader(new LinearGradient(0, outer.bottom, 0, inner.bottom, bottom, stops, Shader.TileMode.CLAMP));
        quad(canvas, paint, outer.left, outer.bottom, outer.right, outer.bottom, inner.right, inner.bottom, inner.left, inner.bottom);
        paint.setShader(new LinearGradient(outer.left, 0, inner.left, 0, left, stops, Shader.TileMode.CLAMP));
        quad(canvas, paint, outer.left, outer.top, outer.left, outer.bottom, inner.left, inner.bottom, inner.left, inner.top);
        paint.setShader(new LinearGradient(outer.right, 0, inner.right, 0, right, stops, Shader.TileMode.CLAMP));
        quad(canvas, paint, outer.right, outer.top, outer.right, outer.bottom, inner.right, inner.bottom, inner.right, inner.top);
        paint.setShader(null);
    }

    private static void quad(Canvas canvas, Paint paint,
            float ax, float ay, float bx, float by, float cx, float cy, float dx, float dy) {
        Path path = new Path();
        path.moveTo(ax, ay);
        path.lineTo(bx, by);
        path.lineTo(cx, cy);
        path.lineTo(dx, dy);
        path.close();
        canvas.drawPath(path, paint);
    }

    private void drawCaption(Canvas canvas, RectF output, Typeface typeface, Paint paint) {
        if (caption.isEmpty()) return;
        paint.setTypeface(typeface);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(Math.min(output.width(), output.height()) * textSize / 100f);
        String[] lines = caption.split("\n", -1);
        float maxLine = 0;
        for (String line : lines) maxLine = Math.max(maxLine, paint.measureText(line));
        if (maxLine > output.width() * .93f) {
            paint.setTextSize(paint.getTextSize() * output.width() * .93f / maxLine);
            maxLine = output.width() * .93f;
        }
        float spacing = paint.getFontSpacing();
        float center = spacing * (lines.length - 1) / 2;
        float x = clamp(textX * output.width(), maxLine / 2, output.width() - maxLine / 2);
        float baseline = clamp(textY * output.height() - (paint.ascent() + paint.descent()) / 2,
                center - paint.ascent(), output.height() - center - paint.descent());
        paint.setColor(TEXT_COLORS[textColor]);
        if (textColor == 0) paint.setShadowLayer(paint.getTextSize() * .045f, 0,
                paint.getTextSize() * .027f, 0x52000000);
        for (int i = 0; i < lines.length; i++) {
            canvas.drawText(lines[i], x, baseline - center + i * spacing, paint);
        }
    }

    static float clamp(float value, float minimum, float maximum) {
        return Math.max(minimum, Math.min(maximum, value));
    }
}
