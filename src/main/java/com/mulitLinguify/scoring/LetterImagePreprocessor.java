package com.mulitLinguify.scoring;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;

/**
 * Turns a canvas PNG into the MobileNet input. Ink of any colour becomes black
 * on a white square, matching training/train_letter_classifier.py.
 */
public final class LetterImagePreprocessor {

    public static final int SIZE = 128;
    public static final int INNER = 96;
    static final int ALPHA_MIN = 20;
    static final int DARKNESS_MIN = 25;
    static final int MIN_INK = 8;
    static final double PAD_RATIO = 0.12;
    static final int MIN_PAD = 4;
    public static final float[] MEAN = {0.485f, 0.456f, 0.406f};
    public static final float[] STD = {0.229f, 0.224f, 0.225f};

    private LetterImagePreprocessor() {
    }

    /** @return NCHW features, or null when the drawing has no ink */
    public static float[] toModelInput(byte[] png) throws IOException {
        BufferedImage raw = ImageIO.read(new ByteArrayInputStream(png));
        if (raw == null) {
            throw new IOException("Image could not be read");
        }
        BufferedImage argb = new BufferedImage(raw.getWidth(), raw.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D copy = argb.createGraphics();
        copy.drawImage(raw, 0, 0, null);
        copy.dispose();

        int width = argb.getWidth();
        int height = argb.getHeight();
        boolean[] ink = new boolean[width * height];
        int minX = width;
        int minY = height;
        int maxX = -1;
        int maxY = -1;
        int inkCount = 0;
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                if (!isInk(argb.getRGB(x, y))) {
                    continue;
                }
                ink[y * width + x] = true;
                inkCount++;
                minX = Math.min(minX, x);
                minY = Math.min(minY, y);
                maxX = Math.max(maxX, x);
                maxY = Math.max(maxY, y);
            }
        }
        if (inkCount < MIN_INK) {
            return null;
        }

        int side = Math.max(maxY - minY + 1, maxX - minX + 1);
        int pad = Math.max(MIN_PAD, (int) Math.round(side * PAD_RATIO));
        minX = Math.max(0, minX - pad);
        minY = Math.max(0, minY - pad);
        maxX = Math.min(width - 1, maxX + pad);
        maxY = Math.min(height - 1, maxY + pad);
        int cropWidth = maxX - minX + 1;
        int cropHeight = maxY - minY + 1;

        BufferedImage binary = new BufferedImage(cropWidth, cropHeight, BufferedImage.TYPE_BYTE_GRAY);
        for (int y = 0; y < cropHeight; y++) {
            for (int x = 0; x < cropWidth; x++) {
                int color = ink[(minY + y) * width + (minX + x)] ? 0 : 255;
                int pixel = (color << 16) | (color << 8) | color;
                binary.setRGB(x, y, pixel);
            }
        }

        double scale = INNER / (double) Math.max(cropWidth, cropHeight);
        int newWidth = Math.max(1, (int) Math.round(cropWidth * scale));
        int newHeight = Math.max(1, (int) Math.round(cropHeight * scale));
        BufferedImage canvas = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = canvas.createGraphics();
        graphics.setColor(Color.WHITE);
        graphics.fillRect(0, 0, SIZE, SIZE);
        graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        int left = (SIZE - newWidth) / 2;
        int top = (SIZE - newHeight) / 2;
        graphics.drawImage(binary, left, top, newWidth, newHeight, null);
        graphics.dispose();

        float[] nchw = new float[3 * SIZE * SIZE];
        int plane = SIZE * SIZE;
        for (int y = 0; y < SIZE; y++) {
            for (int x = 0; x < SIZE; x++) {
                int pixel = canvas.getRGB(x, y);
                int base = y * SIZE + x;
                nchw[base] = normalize((pixel >> 16) & 0xff, 0);
                nchw[plane + base] = normalize((pixel >> 8) & 0xff, 1);
                nchw[2 * plane + base] = normalize(pixel & 0xff, 2);
            }
        }
        return nchw;
    }

    private static float normalize(int channel, int index) {
        return ((channel / 255f) - MEAN[index]) / STD[index];
    }

    static boolean isInk(int argb) {
        int alpha = (argb >>> 24) & 0xff;
        int red = (argb >> 16) & 0xff;
        int green = (argb >> 8) & 0xff;
        int blue = argb & 0xff;
        int darkness = 255 - Math.min(red, Math.min(green, blue));
        return alpha > ALPHA_MIN && darkness > DARKNESS_MIN;
    }
}
