package com.mulitLinguify.scoring;

import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class LetterImagePreprocessorTest {

    @Test
    void blankImageHasNoInk() throws IOException {
        assertNull(LetterImagePreprocessor.toModelInput(png(new Color(255, 255, 255, 255), false)));
    }

    @Test
    void purpleStrokeBecomesModelInput() throws IOException {
        float[] input = LetterImagePreprocessor.toModelInput(png(new Color(0x32, 0x00, 0x6e, 255), true));

        assertEquals(3 * LetterImagePreprocessor.SIZE * LetterImagePreprocessor.SIZE, input.length);
        assertTrue(Float.isFinite(input[0]));
    }

    private static byte[] png(Color color, boolean drawStroke) throws IOException {
        BufferedImage image = new BufferedImage(80, 60, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(new Color(255, 255, 255, 0));
        graphics.fillRect(0, 0, 80, 60);
        if (drawStroke) {
            graphics.setColor(color);
            graphics.fillRect(10, 15, 40, 8);
        }
        graphics.dispose();
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(image, "png", output);
        return output.toByteArray();
    }
}
