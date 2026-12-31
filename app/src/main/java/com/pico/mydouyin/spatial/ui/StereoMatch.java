// DepthFlix for PICO, Copyright (c) 2026 nautymac. See assets/DepthFlix-LICENSE.txt.
package com.pico.mydouyin.spatial.ui;

/**
 * Tells from the pixels whether a frame holds the two eyes' pictures, side by side or one above
 * the other.
 *
 * The two pictures of a pair are the same scene seen from two places: every part of one is found
 * in the other, a little to the left or right. So the halves are not compared where they lie.
 * One half is first slid over the other as a whole, to take out the offset the pair was made
 * with, and then small blocks look for their match close to that place. A pair is a frame where
 * most blocks find one.
 *
 * Comparing the halves where they lie (what was done before) only works for film. Game
 * screenshots are made with far more parallax, and that rule called about half of them flat;
 * a half-width one has no other clue, so it was then converted from 2D. Measured on 1,029
 * full-width pairs from two years of 3D screenshots, this one misses 34, most of which are not
 * pairs at all (wide collages), and it calls 12 of their 1,029 single eyes a pair, most of them
 * screenshots of two windows with the same content.
 *
 * No Android in here, so that it can be run over a folder of pictures on a PC.
 */
final class StereoMatch {

    static final int UNSURE = -1, MONO = 0, SBS = 1, TB = 2;

    /** What a frame has to be brought down to before it is given to {@link #classify}. */
    static final int MAX_WIDTH = 640;

    /** Each half is compared at this size, whatever its shape. */
    private static final int EW = 160, EH = 90;
    /** A frame flatter than this (black, a fade) says nothing. */
    private static final float MIN_CONTRAST = 8f;
    /** How far a whole half may be off, of its width. Measured up to 11.7%. */
    private static final float GLOBAL = 0.15f;
    /** How far a block may be from there, of the width: the depth of the scene itself. */
    private static final float LOCAL = 0.05f;
    private static final int BLOCK = 16, STEP = 8;
    /** A block flatter than this fits anywhere. */
    private static final float MIN_TEXTURE = 5f;
    /** A block has found its match when the difference is under this share of its own contrast. */
    private static final float MATCH = 0.42f;
    /** Fewer blocks than this is not enough to go by. */
    private static final int MIN_BLOCKS = 12;
    /** The share of blocks that must have found their match. */
    private static final float ENOUGH = 0.50f;
    /** ... and it must be this much more than the other way of halving does. */
    private static final float TIMES = 2.0f, AND = 0.18f;

    private StereoMatch() {}

    /**
     * @param gray   brightness, row by row, of a frame no wider than about {@link #MAX_WIDTH}
     * @param shares if not null, receives the share of matching blocks for side by side and for
     *               top and bottom (for the log)
     */
    static int classify(float[] gray, int w, int h, float[] shares) {
        if (w < 32 || h < 32) return UNSURE;
        float[] left  = shrink(gray, w, 0, 0, w / 2, h);
        float[] right = shrink(gray, w, w / 2, 0, w / 2, h);
        float[] top   = shrink(gray, w, 0, 0, w, h / 2);
        float[] bottom = shrink(gray, w, 0, h / 2, w, h / 2);

        if (Math.max(contrast(left), contrast(right)) < MIN_CONTRAST
                || Math.max(contrast(top), contrast(bottom)) < MIN_CONTRAST) {
            return UNSURE;
        }
        float sbs = share(left, right);
        float tb = share(top, bottom);
        if (shares != null && shares.length >= 2) {
            shares[0] = sbs;
            shares[1] = tb;
        }
        if (sbs >= ENOUGH && sbs >= TIMES * tb + AND) return SBS;
        if (tb >= ENOUGH && tb >= TIMES * sbs + AND) return TB;
        return MONO;
    }

    /** The share of textured blocks of {@code a} that are found in {@code b}, a little sideways. */
    private static float share(float[] a, float[] b) {
        int maxD = Math.round(EW * GLOBAL);
        int d0 = 0;
        float best = Float.MAX_VALUE;
        for (int d = -maxD; d <= maxD; d++) {
            int m = Math.abs(d) + 2;
            float sum = 0;
            int count = 0;
            // Not the top and bottom eighth: letterbox bars and subtitles are there.
            for (int y = EH / 8; y < EH * 7 / 8; y++) {
                int row = y * EW;
                for (int x = m; x < EW - m; x++) {
                    sum += Math.abs(a[row + x] - b[row + x + d]);
                    count++;
                }
            }
            sum /= count;
            if (sum < best) {
                best = sum;
                d0 = d;
            }
        }
        // The best place is the end of the search: there was no place. Flat pictures end up here.
        if (Math.abs(d0) >= maxD) return 0f;

        int local = Math.max(4, Math.round(EW * LOCAL));
        int margin = Math.abs(d0) + local + 2;
        int blocks = 0, matched = 0;
        for (int by = 0; by + BLOCK <= EH; by += STEP) {
            for (int bx = margin; bx + BLOCK <= EW - margin; bx += STEP) {
                float texture = texture(a, bx, by);
                if (texture < MIN_TEXTURE) continue;
                blocks++;
                float least = Float.MAX_VALUE;
                for (int d = d0 - local; d <= d0 + local; d++) {
                    least = Math.min(least, difference(a, b, bx, by, d));
                }
                if (least < MATCH * texture) matched++;
            }
        }
        return blocks < MIN_BLOCKS ? 0f : (float) matched / blocks;
    }

    private static float difference(float[] a, float[] b, int bx, int by, int d) {
        float sum = 0;
        for (int y = 0; y < BLOCK; y++) {
            int row = (by + y) * EW + bx;
            for (int x = 0; x < BLOCK; x++) {
                sum += Math.abs(a[row + x] - b[row + x + d]);
            }
        }
        return sum / (BLOCK * BLOCK);
    }

    private static float texture(float[] a, int bx, int by) {
        float sum = 0, squares = 0;
        for (int y = 0; y < BLOCK; y++) {
            int row = (by + y) * EW + bx;
            for (int x = 0; x < BLOCK; x++) {
                float v = a[row + x];
                sum += v;
                squares += v * v;
            }
        }
        float n = BLOCK * BLOCK;
        float mean = sum / n;
        return (float) Math.sqrt(Math.max(0f, squares / n - mean * mean));
    }

    private static float contrast(float[] a) {
        double sum = 0, squares = 0;
        for (float v : a) {
            sum += v;
            squares += v * v;
        }
        double mean = sum / a.length;
        return (float) Math.sqrt(Math.max(0, squares / a.length - mean * mean));
    }

    /** The part (x0, y0, w, h) of the frame at EW x EH, each point the mean of what it covers. */
    private static float[] shrink(float[] gray, int stride, int x0, int y0, int w, int h) {
        float[] out = new float[EW * EH];
        for (int j = 0; j < EH; j++) {
            int ya = y0 + j * h / EH;
            int yb = Math.max(ya + 1, y0 + (j + 1) * h / EH);
            for (int i = 0; i < EW; i++) {
                int xa = x0 + i * w / EW;
                int xb = Math.max(xa + 1, x0 + (i + 1) * w / EW);
                float sum = 0;
                for (int y = ya; y < yb; y++) {
                    int row = y * stride;
                    for (int x = xa; x < xb; x++) sum += gray[row + x];
                }
                out[j * EW + i] = sum / ((yb - ya) * (xb - xa));
            }
        }
        return out;
    }
}

