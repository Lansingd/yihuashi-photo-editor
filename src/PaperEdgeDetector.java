package com.yihuashi.pic;

import java.util.ArrayList;
import java.util.List;

final class PaperEdgeDetector {
    private static final int MAX_ANGLE = 44;
    private static final int ANGLE_STEP = 2;
    private static final int CANDIDATES_PER_SIDE = 10;
    private static final int SIDE_SAMPLES = 24;
    private final int width, height;
    private final float[][] signal;

    private PaperEdgeDetector(int[] pixels, int width, int height) {
        this.width = width;
        this.height = height;
        float[][] raw = new float[3][pixels.length];
        for (int i = 0; i < pixels.length; i++) {
            int rgb = pixels[i];
            int red = rgb >> 16 & 255, green = rgb >> 8 & 255, blue = rgb & 255;
            raw[0][i] = (red * 54 + green * 183 + blue * 19) / 256f;
            raw[1][i] = (red - green) * .67f;
            raw[2][i] = (blue - green) * .67f;
        }
        signal = new float[raw.length][];
        for (int channel = 0; channel < raw.length; channel++) {
            float[] source = raw[channel];
            float[] filtered = signal[channel] = source.clone();
            for (int y = 1; y < height - 1; y++) {
                for (int x = 1; x < width - 1; x++) {
                    int p = y * width + x;
                    filtered[p] = (4 * source[p] + source[p - 1] + source[p + 1] + source[p - width] + source[p + width]) / 8;
                }
            }
        }
    }

    static float[] detect(int[] pixels, int width, int height) {
        if (Math.min(width, height) < 48) return null;
        return new PaperEdgeDetector(pixels, width, height).find();
    }

    private float[] find() {
        List<Line> horizontal = findLines(true);
        List<Line> vertical = findLines(false);
        List<Line> top = onSide(horizontal, true, height);
        List<Line> bottom = onSide(horizontal, false, height);
        List<Line> left = onSide(vertical, true, width);
        List<Line> right = onSide(vertical, false, width);
        Edges best = null;
        float bestScore = 0;
        for (Line a : top) {
            for (Line c : bottom) {
                for (Line d : left) {
                    for (Line b : right) {
                        Edges candidate = new Edges(a, b, c, d);
                        float score = score(candidate);
                        if (score > bestScore) {
                            best = candidate;
                            bestScore = score;
                        }
                    }
                }
            }
        }
        if (best == null) return null;
        Edges refined = refine(best);
        if (score(refined) >= bestScore * .92f) best = refined;
        float[] corners = best.corners;
        float centerX = (corners[0] + corners[2] + corners[4] + corners[6]) / 4;
        float centerY = (corners[1] + corners[3] + corners[5] + corners[7]) / 4;
        for (int i = 0; i < corners.length; i += 2) {
            // Keep the interpolated output just inside the detected paper edge.
            corners[i] = (corners[i] * .994f + centerX * .006f) / (width - 1);
            corners[i + 1] = (corners[i + 1] * .994f + centerY * .006f) / (height - 1);
        }
        return corners;
    }

    private List<Line> findLines(boolean horizontal) {
        int span = horizontal ? width : height;
        int depth = horizontal ? height : width;
        int margin = Math.max(2, depth / 180);
        float center = (span - 1) / 2f;
        int angles = MAX_ANGLE * 2 / ANGLE_STEP + 1;
        float[] slopes = new float[angles];
        float[][] votes = new float[angles][depth];
        for (int angle = 0; angle < angles; angle++) {
            slopes[angle] = (float) Math.tan(Math.toRadians(angle * ANGLE_STEP - MAX_ANGLE));
        }
        int stride = horizontal ? width : 1;
        int across = horizontal ? 1 : width;
        for (int along = 2; along < span - 2; along++) {
            for (int normal = margin; normal < depth - margin; normal++) {
                int pixel = along * across + normal * stride;
                float change = gradient(pixel + stride, pixel - stride);
                if (change < 2.7f || change < .76f * gradient(pixel + across, pixel - across)) continue;
                float previous = gradient(pixel, pixel - 2 * stride);
                float next = gradient(pixel + 2 * stride, pixel);
                if (change < previous || change <= next) continue;
                float strength = 1 + Math.min(change, 45) / 24;
                for (int angle = 0; angle < angles; angle++) {
                    int intercept = Math.round(normal - slopes[angle] * (along - center));
                    if (intercept >= margin && intercept < depth - margin) {
                        votes[angle][intercept] += strength;
                    }
                }
            }
        }
        List<Line> peaks = new ArrayList<>();
        for (int angle = 0; angle < angles; angle++) {
            float[] row = votes[angle];
            for (int intercept = margin; intercept < depth - margin; intercept++) {
                if (row[intercept] < row[intercept - 1] || row[intercept] <= row[intercept + 1]) continue;
                float strength = row[intercept] + .55f * (row[intercept - 1] + row[intercept + 1]);
                if (strength >= span * .085f) peaks.add(new Line(center, slopes[angle], intercept, strength));
            }
        }
        peaks.sort((a, b) -> Float.compare(b.strength, a.strength));
        return peaks;
    }

    private float gradient(int a, int b) {
        float strongest = 0;
        for (float[] channel : signal) strongest = Math.max(strongest, Math.abs(channel[a] - channel[b]));
        return strongest;
    }

    private static List<Line> onSide(List<Line> peaks, boolean near, int depth) {
        List<Line> selected = new ArrayList<>();
        for (Line peak : peaks) {
            if (near ? peak.intercept > depth * .64f : peak.intercept < depth * .36f) continue;
            boolean duplicate = false;
            for (Line previous : selected) {
                float distance = Math.abs(peak.intercept - previous.intercept)
                        + Math.abs(peak.slope - previous.slope) * peak.center * .70f;
                if (distance < Math.max(5, depth * .022f)) {
                    duplicate = true;
                    break;
                }
            }
            if (!duplicate) selected.add(peak);
            if (selected.size() == CANDIDATES_PER_SIDE) break;
        }
        return selected;
    }

    private float score(Edges edges) {
        float coverage = areaFraction(edges.corners);
        if (coverage == 0) return 0;
        float total = 0, weakest = Float.MAX_VALUE;
        float offset = Math.max(2.5f, Math.min(width, height) * .014f);
        for (int side = 0; side < 4; side++) {
            Segment segment = new Segment(edges.corners, side);
            float strongest = 0;
            for (int channel = 0; channel < signal.length; channel++) {
                int positive = 0, negative = 0;
                float difference = 0;
                for (int i = 0; i < SIDE_SAMPLES; i++) {
                    float fraction = .08f + .84f * (i + .5f) / SIDE_SAMPLES;
                    float x = segment.x + fraction * segment.dx;
                    float y = segment.y + fraction * segment.dy;
                    float contrast = difference(channel, segment, x, y, offset);
                    if (contrast >= 3.4f) positive++;
                    if (contrast <= -3.4f) negative++;
                    difference += Math.max(-44, Math.min(44, contrast));
                }
                int sign = positive >= negative ? 1 : -1;
                int supported = Math.max(positive, negative);
                if (supported < SIDE_SAMPLES * .50f) continue;
                float quality = Math.max(0, difference * sign) / SIDE_SAMPLES * supported / SIDE_SAMPLES;
                if (quality > strongest) {
                    strongest = quality;
                    edges.channels[side] = channel;
                    edges.signs[side] = sign;
                }
            }
            if (strongest < 3.8f) return 0;
            total += strongest;
            weakest = Math.min(weakest, strongest);
        }
        if (coverage < .24f && weakest < 7) return 0;
        return (total / 4 + weakest * .75f) * (.40f + coverage * 1.10f);
    }

    private float difference(int channel, Segment side, float x, float y, float offset) {
        return sample(channel, x + side.nx * offset, y + side.ny * offset)
                - sample(channel, x - side.nx * offset, y - side.ny * offset);
    }

    private float areaFraction(float[] corners) {
        float total = 0;
        float horizontal = 0, vertical = 0;
        float scale = width * (float) height;
        for (int a = 0; a < 8; a += 2) {
            int b = (a + 2) % 8, c = (a + 4) % 8;
            float x = corners[a], y = corners[a + 1];
            if (!(x >= 1 && x <= width - 2 && y >= 1 && y <= height - 2)) return 0;
            float dx = corners[b] - x, dy = corners[b + 1] - y;
            float cross = dx * (corners[c + 1] - corners[b + 1]) - dy * (corners[c] - corners[b]);
            if (cross < scale * .028f) return 0;
            if (a % 4 == 0) horizontal += Math.hypot(dx, dy);
            else vertical += Math.hypot(dx, dy);
            total += x * corners[b + 1] - y * corners[b];
        }
        float ratio = horizontal / vertical;
        float area = total / (2 * scale);
        return area >= .13f && ratio >= .36f && ratio <= 2.75f ? area : 0;
    }

    private Edges refine(Edges region) {
        Line[] lines = region.lines.clone();
        int search = Math.max(3, Math.round(Math.min(width, height) * .022f));
        for (int side = 0; side < 4; side++) {
            Segment segment = new Segment(region.corners, side);
            boolean horizontal = side % 2 == 0;
            Line old = lines[side];
            float sumX = 0, sumY = 0, sumXX = 0, sumXY = 0, count = 0;
            for (int i = 0; i < SIDE_SAMPLES; i++) {
                float fraction = .10f + .8f * (i + .5f) / SIDE_SAMPLES;
                float x = segment.x + fraction * segment.dx;
                float y = segment.y + fraction * segment.dy;
                float best = 2.4f;
                int offset = 0;
                for (int distance = -search; distance <= search; distance++) {
                    float cx = x + segment.nx * distance, cy = y + segment.ny * distance;
                    float edge = region.signs[side] * difference(region.channels[side], segment, cx, cy, 1);
                    float weight = edge / (1 + Math.abs(distance) * .095f);
                    if (weight > best) {
                        best = weight;
                        offset = distance;
                    }
                }
                if (best == 2.4f) continue;
                x += segment.nx * offset;
                y += segment.ny * offset;
                float along = (horizontal ? x : y) - old.center;
                float normal = horizontal ? y : x;
                sumX += along;
                sumY += normal;
                sumXX += along * along;
                sumXY += along * normal;
                count++;
            }
            if (count >= SIDE_SAMPLES * .60f) {
                float slope = (sumXY * count - sumX * sumY) / (sumXX * count - sumX * sumX);
                float intercept = (sumY - slope * sumX) / count;
                if (Math.abs(slope - old.slope) < .10f && Math.abs(intercept - old.intercept) < search) {
                    lines[side] = new Line(old.center, slope, intercept, old.strength);
                }
            }
        }
        return new Edges(lines[0], lines[1], lines[2], lines[3]);
    }

    private float sample(int channel, float x, float y) {
        x = Math.max(0, Math.min(width - 1.001f, x));
        y = Math.max(0, Math.min(height - 1.001f, y));
        int left = (int) x, top = (int) y, pixel = top * width + left;
        float horizontal = x - left, vertical = y - top;
        float[] data = signal[channel];
        float a = data[pixel] * (1 - horizontal) + data[pixel + 1] * horizontal;
        float b = data[pixel + width] * (1 - horizontal) + data[pixel + width + 1] * horizontal;
        return a * (1 - vertical) + b * vertical;
    }

    private static final class Line {
        final float center, slope, intercept, strength;

        Line(float center, float slope, float intercept, float strength) {
            this.center = center;
            this.slope = slope;
            this.intercept = intercept;
            this.strength = strength;
        }

        float origin() { return intercept - slope * center; }
    }

    private static final class Edges {
        final Line[] lines;
        final float[] corners = new float[8];
        final int[] channels = new int[4];
        final int[] signs = new int[4];

        Edges(Line top, Line right, Line bottom, Line left) {
            lines = new Line[]{top, right, bottom, left};
            intersect(top, left, 0);
            intersect(top, right, 2);
            intersect(bottom, right, 4);
            intersect(bottom, left, 6);
        }

        private void intersect(Line horizontal, Line vertical, int index) {
            float x = (vertical.origin() + vertical.slope * horizontal.origin()) / (1 - vertical.slope * horizontal.slope);
            corners[index] = x;
            corners[index + 1] = horizontal.origin() + horizontal.slope * x;
        }
    }

    private static final class Segment {
        final float x, y, dx, dy, nx, ny;

        Segment(float[] corners, int side) {
            int a = side * 2, b = (a + 2) % 8;
            x = corners[a];
            y = corners[a + 1];
            dx = corners[b] - x;
            dy = corners[b + 1] - y;
            float length = (float) Math.hypot(dx, dy);
            nx = -dy / length;
            ny = dx / length;
        }
    }
}
