package com.yihuashi.pic;

final class TextureInpaint {
    private static final int CLEAN = 0;
    private static final int HOLE = 1;
    private static final int FILLED = 2;
    private final int width, height, cellRadius, matchRadius, searchRadius;
    private final int[] donors, result, excluded, offsetX, offsetY;
    private final byte[] state;
    private final int[] sampleX, sampleY, sampleColor, sampleWeight;
    private static final int[][] DIRECTIONS = {{1, 0}, {0, 1}, {1, 1}, {1, -1},
            {2, 1}, {2, -1}, {1, 2}, {1, -2}};
    private final int[] context;
    private final int maxBridge;
    private int sampleCount, sampleWeights, bestX, bestY;
    private double bestScore;

    private TextureInpaint(int[] pixels, int[] context, int[] mask, int[] repaired, int width, int height, float diameter) {
        this.width = width;
        this.height = height;
        cellRadius = Math.max(3, Math.min(12, Math.round(diameter * .19f)));
        matchRadius = cellRadius * 2 + 2;
        searchRadius = Math.min(142, Math.max(matchRadius * 3, Math.round(diameter * 2.5f)));
        donors = pixels;
        this.context = context;
        maxBridge = Math.min(160, Math.max(6, Math.round(diameter * 1.2f)));
        result = context.clone();
        state = new byte[pixels.length];
        offsetX = new int[pixels.length];
        offsetY = new int[pixels.length];
        excluded = new int[(width + 1) * (height + 1)];
        int samples = (2 * matchRadius + 1) * (2 * matchRadius + 1);
        sampleX = new int[samples];
        sampleY = new int[samples];
        sampleColor = new int[samples];
        sampleWeight = new int[samples];
        for (int y = 0; y < height; y++) {
            int row = 0;
            for (int x = 0; x < width; x++) {
                int i = y * width + x;
                int alpha = mask[i] >>> 24;
                if (alpha >= 4) state[i] = HOLE;
                if (alpha != 0 || repaired[i] >>> 24 >= 8) row++;
                int p = (y + 1) * (width + 1) + x + 1;
                excluded[p] = excluded[p - width - 1] + row;
            }
        }
    }

    static int[] fill(int[] pixels, int[] context, int[] mask, int[] repaired, int width, int height, float diameter) {
        return new TextureInpaint(pixels, context, mask, repaired, width, height, diameter).fill(mask);
    }

    private int[] fill(int[] mask) {
        int[] order = new int[state.length];
        boolean[] queued = new boolean[state.length];
        int count = 0;
        for (int p = 0; p < state.length; p++) {
            if (state[p] != HOLE || !hasCleanNeighbor(p)) continue;
            queued[p] = true;
            order[count++] = p;
        }
        for (int i = 0; i < count; i++) {
            int p = order[i], x = p % width, y = p / width;
            if (state[p] == HOLE) fillCell(x, y);
            if (x > 0) count = enqueue(p - 1, queued, order, count);
            if (x + 1 < width) count = enqueue(p + 1, queued, order, count);
            if (y > 0) count = enqueue(p - width, queued, order, count);
            if (y + 1 < height) count = enqueue(p + width, queued, order, count);
        }
        int[] patch = new int[result.length];
        for (int p = 0; p < result.length; p++) {
            if (state[p] == FILLED) patch[p] = (mask[p] & 0xff000000) | (result[p] & 0x00ffffff);
        }
        return patch;
    }

    private boolean hasCleanNeighbor(int p) {
        int x = p % width;
        return (x > 0 && state[p - 1] == CLEAN) || (x + 1 < width && state[p + 1] == CLEAN)
                || (p >= width && state[p - width] == CLEAN) || (p + width < state.length && state[p + width] == CLEAN);
    }

    private int enqueue(int p, boolean[] queued, int[] order, int count) {
        if (state[p] != CLEAN && !queued[p]) {
            queued[p] = true;
            order[count++] = p;
        }
        return count;
    }

    private void fillCell(int x, int y) {
        collectContext(x, y);
        int left = Math.max(0, x - matchRadius), right = Math.min(width - 1, x + matchRadius);
        int top = Math.max(0, y - matchRadius), bottom = Math.min(height - 1, y + matchRadius);
        bestScore = Double.POSITIVE_INFINITY;
        for (int j = Math.max(0, y - cellRadius * 2); j <= Math.min(height - 1, y + cellRadius * 2); j += cellRadius) {
            for (int i = Math.max(0, x - cellRadius * 2); i <= Math.min(width - 1, x + cellRadius * 2); i += cellRadius) {
                int p = j * width + i;
                if (state[p] == FILLED) consider(offsetX[p], offsetY[p], left, top, right, bottom);
            }
        }
        int step = Math.max(3, cellRadius / 2);
        for (int dy = -searchRadius; dy <= searchRadius; dy += step) {
            for (int dx = -searchRadius; dx <= searchRadius; dx += step) {
                consider(dx, dy, left, top, right, bottom);
            }
        }
        if (bestScore != Double.POSITIVE_INFINITY) {
            int coarseX = bestX, coarseY = bestY;
            for (int dy = coarseY - step; dy <= coarseY + step; dy++) {
                for (int dx = coarseX - step; dx <= coarseX + step; dx++) {
                    consider(dx, dy, left, top, right, bottom);
                }
            }
        }
        // Distinctive brushwork rarely has a local duplicate. Prefer continuation across the
        // mask in that case and copy texture only where the surroundings actually agree.
        double error = bestScore / Math.max(1, sampleWeights);
        double texture = sampleCount < 8 ? 0 : Math.max(0, Math.min(1, (420 - error) / 300));
        for (int j = Math.max(0, y - cellRadius); j <= Math.min(height - 1, y + cellRadius); j++) {
            for (int i = Math.max(0, x - cellRadius); i <= Math.min(width - 1, x + cellRadius); i++) {
                int p = j * width + i;
                if (state[p] != HOLE) continue;
                int donor = texture > 0 ? donors[(j + bestY) * width + i + bestX] : 0;
                int continuation = texture < 1 ? bridge(i, j) : 0;
                if (continuation == 0 && texture == 0) continue;
                result[p] = continuation == 0 ? donor : mix(continuation, donor, texture);
                state[p] = FILLED;
                if (texture > 0) {
                    offsetX[p] = bestX;
                    offsetY[p] = bestY;
                }
            }
        }
    }

    private void collectContext(int x, int y) {
        sampleCount = 0;
        sampleWeights = 0;
        int step = cellRadius < 6 ? 1 : 3;
        for (int j = Math.max(0, y - matchRadius); j <= Math.min(height - 1, y + matchRadius); j += step) {
            for (int i = Math.max(0, x - matchRadius); i <= Math.min(width - 1, x + matchRadius); i += step) {
                int p = j * width + i;
                if (state[p] == HOLE) continue;
                sampleX[sampleCount] = i;
                sampleY[sampleCount] = j * width;
                sampleColor[sampleCount] = result[p];
                sampleWeight[sampleCount] = state[p] == CLEAN ? 4 : 2;
                sampleWeights += sampleWeight[sampleCount];
                sampleCount++;
            }
        }
    }

    private void consider(int dx, int dy, int left, int top, int right, int bottom) {
        int a = left + dx, b = top + dy, c = right + dx + 1, d = bottom + dy + 1;
        if (a < 0 || b < 0 || c > width || d > height) return;
        int stride = width + 1;
        if (excluded[d * stride + c] - excluded[d * stride + a] - excluded[b * stride + c] + excluded[b * stride + a] != 0) return;
        double score = (dx * dx + dy * dy) * .009 * Math.max(1, sampleCount);
        int shift = dy * width + dx;
        for (int i = 0; i < sampleCount && score < bestScore; i++) {
            int candidate = donors[sampleY[i] + sampleX[i] + shift];
            score += sampleWeight[i] * colorError(sampleColor[i], candidate);
        }
        if (score < bestScore) {
            bestScore = score;
            bestX = dx;
            bestY = dy;
        }
    }

    private static int colorError(int first, int second) {
        int red = (first >> 16 & 255) - (second >> 16 & 255);
        int green = (first >> 8 & 255) - (second >> 8 & 255);
        int blue = (first & 255) - (second & 255);
        return Math.min(6000, red * red + 2 * green * green + blue * blue);
    }

    private int bridge(int x, int y) {
        double red = 0, green = 0, blue = 0, total = 0;
        for (int[] direction : DIRECTIONS) {
            int dx = direction[0], dy = direction[1];
            int before = findContext(x, y, -dx, -dy);
            int after = findContext(x, y, dx, dy);
            if (before == 0 && after == 0) continue;
            int first = before >> 24, second = after >> 24;
            double weight, distanceScale = Math.sqrt(dx * dx + dy * dy);
            int value;
            if (first > 0 && second > 0) {
                value = mix(before, after, first / (double) (first + second));
                double agreement = 1 / (1 + colorError(before, after) / 720.0);
                weight = agreement / ((first + second) * distanceScale + 4);
            } else {
                value = before == 0 ? after : before;
                weight = .12 / ((first + second) * distanceScale + 4);
            }
            red += (value >> 16 & 255) * weight;
            green += (value >> 8 & 255) * weight;
            blue += (value & 255) * weight;
            total += weight;
        }
        if (total == 0) return 0;
        return rgb((int) Math.round(red / total), (int) Math.round(green / total), (int) Math.round(blue / total));
    }

    private int findContext(int x, int y, int dx, int dy) {
        for (int distance = 1; distance <= Math.min(maxBridge, 127); distance++) {
            x += dx;
            y += dy;
            if (x < 0 || y < 0 || x >= width || y >= height) break;
            int p = y * width + x;
            if (state[p] == CLEAN) return (distance << 24) | (context[p] & 0x00ffffff);
        }
        return 0;
    }

    private static int mix(int first, int second, double amount) {
        double keep = 1 - amount;
        return rgb((int) Math.round((first >> 16 & 255) * keep + (second >> 16 & 255) * amount),
                (int) Math.round((first >> 8 & 255) * keep + (second >> 8 & 255) * amount),
                (int) Math.round((first & 255) * keep + (second & 255) * amount));
    }

    private static int rgb(int red, int green, int blue) {
        return 0xff000000 | red << 16 | green << 8 | blue;
    }
}
