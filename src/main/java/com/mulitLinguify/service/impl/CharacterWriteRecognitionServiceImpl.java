package com.mulitLinguify.service.impl;

import com.google.protobuf.ByteString;
import com.mulitLinguify.dto.WriteRequestDTO;
import com.mulitLinguify.dto.WriteResponseDTO;
import com.mulitLinguify.scoring.LetterClassifier;
import com.mulitLinguify.scoring.LetterPrediction;
import com.mulitLinguify.service.contracts.CharacterWriteRecognitionService;
import com.mulitLinguify.utilities.Base64Decoder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.text.Normalizer;

@Component
public class CharacterWriteRecognitionServiceImpl implements CharacterWriteRecognitionService<WriteResponseDTO, WriteRequestDTO> {

    @Autowired
    Base64Decoder base64Decoder;

    @Autowired
    LetterClassifier letterClassifier;

    @Override
    public WriteResponseDTO writerecognize(WriteRequestDTO writeRequestDTO, String lang) throws IOException {
        ByteString imgBytes = base64Decoder.stringDecoder(writeRequestDTO.getDrawnImage());
        if (imgBytes == null) {
            return new WriteResponseDTO("", 0.0d, "Image Sent is not base 64");
        }
        String expected = normalize(writeRequestDTO.getExpectedCharacter());
        if (expected.isEmpty()) {
            return new WriteResponseDTO("", 0.0d, "Expected character is missing");
        }

        LetterPrediction prediction;
        try {
            prediction = letterClassifier.predict(lang, imgBytes.toByteArray());
        } catch (IllegalArgumentException ex) {
            return new WriteResponseDTO("", 0.0d, "Unsupported course");
        }
        if (prediction == null) {
            return new WriteResponseDTO("", 0.0d, "Character is not recognized");
        }

        // The banner multiplies this by 100. A different letter scores 0 so a confident miss cannot pass.
        double accuracy = expected.equals(normalize(prediction.character())) ? prediction.probability() : 0.0d;
        return new WriteResponseDTO(prediction.character(), accuracy, "");
    }

    public static void populateErrorResponse(WriteResponseDTO imageResponseDTO, String errorMessage) {
        imageResponseDTO.setCharacter("");
        imageResponseDTO.setPercentageAccuracy(0d);
        imageResponseDTO.setError(errorMessage);
    }

    private static String normalize(String value) {
        if (value == null) {
            return "";
        }
        return Normalizer.normalize(value.trim(), Normalizer.Form.NFC);
    }
}
