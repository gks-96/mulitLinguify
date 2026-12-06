package com.mulitLinguify.scoring;

import java.io.IOException;

public interface LetterClassifier {

    /**
     * @return the top letter and its probability from 0 to 1, or null when the drawing has no ink
     */
    LetterPrediction predict(String course, byte[] png) throws IOException;
}
