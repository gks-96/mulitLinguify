package com.mulitLinguify.service.impl;

import com.google.protobuf.ByteString;
import com.mulitLinguify.dto.WriteRequestDTO;
import com.mulitLinguify.dto.WriteResponseDTO;
import com.mulitLinguify.scoring.LetterClassifier;
import com.mulitLinguify.scoring.LetterPrediction;
import com.mulitLinguify.utilities.Base64Decoder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class CharacterWriteRecognitionServiceImplTest {

    private CharacterWriteRecognitionServiceImpl service;
    private Base64Decoder base64DecoderMock;
    private LetterClassifier letterClassifier;

    @BeforeEach
    void setup() {
        base64DecoderMock = mock(Base64Decoder.class);
        letterClassifier = mock(LetterClassifier.class);
        service = new CharacterWriteRecognitionServiceImpl();
        service.base64Decoder = base64DecoderMock;
        service.letterClassifier = letterClassifier;
    }

    @Test
    void testWriterecognizeWithInvalidImageTest() throws IOException {
        WriteRequestDTO requestDTO = new WriteRequestDTO("A", "QQ=");
        requestDTO.setExpectedCharacter("ਕ");
        when(base64DecoderMock.stringDecoder(any())).thenReturn(null);

        WriteResponseDTO responseDTO = service.writerecognize(requestDTO, "punjabi");

        assertNotNull(responseDTO);
        assertEquals("", responseDTO.getCharacter());
        assertEquals(0.0d, responseDTO.getPercentageAccuracy());
        assertEquals("Image Sent is not base 64", responseDTO.getError());
    }

    @Test
    void matchingLetterUsesModelProbability() throws IOException {
        WriteRequestDTO requestDTO = new WriteRequestDTO();
        requestDTO.setDrawnImage("YQ==");
        requestDTO.setExpectedCharacter("ਕ");
        when(base64DecoderMock.stringDecoder(any())).thenReturn(ByteString.copyFrom(new byte[]{1}));
        when(letterClassifier.predict(eq("punjabi"), any())).thenReturn(new LetterPrediction("ਕ", 0.91));

        WriteResponseDTO responseDTO = service.writerecognize(requestDTO, "punjabi");

        assertEquals("ਕ", responseDTO.getCharacter());
        assertEquals(0.91d, responseDTO.getPercentageAccuracy());
        assertEquals("", responseDTO.getError());
    }

    @Test
    void differentLetterScoresZero() throws IOException {
        WriteRequestDTO requestDTO = new WriteRequestDTO();
        requestDTO.setDrawnImage("YQ==");
        requestDTO.setExpectedCharacter("ਕ");
        when(base64DecoderMock.stringDecoder(any())).thenReturn(ByteString.copyFrom(new byte[]{1}));
        when(letterClassifier.predict(eq("punjabi"), any())).thenReturn(new LetterPrediction("ਖ", 0.99));

        WriteResponseDTO responseDTO = service.writerecognize(requestDTO, "punjabi");

        assertEquals("ਖ", responseDTO.getCharacter());
        assertEquals(0.0d, responseDTO.getPercentageAccuracy());
        assertEquals("", responseDTO.getError());
    }

    @Test
    void missingExpectedCharacterIsRejected() throws IOException {
        WriteRequestDTO requestDTO = new WriteRequestDTO();
        requestDTO.setDrawnImage("YQ==");
        when(base64DecoderMock.stringDecoder(any())).thenReturn(ByteString.copyFrom(new byte[]{1}));

        WriteResponseDTO responseDTO = service.writerecognize(requestDTO, "english");

        assertEquals("Expected character is missing", responseDTO.getError());
        assertEquals(0.0d, responseDTO.getPercentageAccuracy());
    }

    @Test
    void blankDrawingIsNotRecognized() throws IOException {
        WriteRequestDTO requestDTO = new WriteRequestDTO();
        requestDTO.setDrawnImage("YQ==");
        requestDTO.setExpectedCharacter("A");
        when(base64DecoderMock.stringDecoder(any())).thenReturn(ByteString.copyFrom(new byte[]{1}));
        when(letterClassifier.predict(eq("english"), any())).thenReturn(null);

        WriteResponseDTO responseDTO = service.writerecognize(requestDTO, "english");

        assertEquals("Character is not recognized", responseDTO.getError());
    }

    @Test
    void testpopulateCorrectResponse() {
        WriteResponseDTO expectedResponseDTO = new WriteResponseDTO();
        String errorString = "some error";

        service.populateErrorResponse(expectedResponseDTO, errorString);

        assertEquals(errorString, expectedResponseDTO.getError());
    }
}
