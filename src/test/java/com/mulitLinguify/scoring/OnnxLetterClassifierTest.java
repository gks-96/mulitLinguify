package com.mulitLinguify.scoring;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.awt.FontFormatException;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class OnnxLetterClassifierTest {

    @Test
    void topLogitBecomesTheProbability() {
        float[] logits = {0f, 4f, 1f};
        assertEquals(1, OnnxLetterClassifier.argMax(logits));
        assertTrue(OnnxLetterClassifier.probability(logits, 1) > 0.9);
    }

    @Test
    void englishModelRecognizesADrawnA() throws Exception {
        Assumptions.assumeTrue(arialExists());
        try (OnnxLetterClassifier classifier = classifier()) {
            LetterPrediction prediction = classifier.predict("english", drawnLetter("A"));
            assertEquals("A", prediction.character());
            assertTrue(prediction.probability() >= 0.5, "probability was " + prediction.probability());
        }
    }

    private static OnnxLetterClassifier classifier() throws Exception {
        return new OnnxLetterClassifier();
    }

    static boolean arialExists() {
        return new File("/System/Library/Fonts/Supplemental/Arial.ttf").exists()
                && new File("src/main/resources/models/english.onnx").exists();
    }

    private static byte[] drawnLetter(String letter) throws IOException, FontFormatException {
        Font font = Font.createFont(
                Font.TRUETYPE_FONT,
                new File("/System/Library/Fonts/Supplemental/Arial.ttf")
        ).deriveFont(180f);
        BufferedImage image = new BufferedImage(360, 360, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(Color.WHITE);
        graphics.fillRect(0, 0, 360, 360);
        graphics.setColor(new Color(0x32, 0x00, 0x6e));
        graphics.setFont(font);
        graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        graphics.drawString(letter, 70, 250);
        graphics.dispose();
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(image, "png", output);
        return output.toByteArray();
    }
}
