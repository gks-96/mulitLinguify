package com.mulitLinguify.service.impl;

import tools.jackson.databind.json.JsonMapper;
import com.google.cloud.speech.v1.*;
import com.google.protobuf.ByteString;
import com.mulitLinguify.dto.SoundRequestDTO;
import com.mulitLinguify.dto.SoundResponseDTO;
import com.mulitLinguify.dto.WriteRequestDTO;
import com.mulitLinguify.utilities.Base64Decoder;
import com.mulitLinguify.utilities.LanguageMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

public class CharacterVoiceRecognitionServiceImplTest {

    private CharacterVoiceRecognitionServiceImpl service;
    private Base64Decoder base64DecoderMock;
    private SpeechClient speechClientMock;

    @BeforeEach
    void setUp() {
        base64DecoderMock = mock(Base64Decoder.class);
        speechClientMock = mock(SpeechClient.class);
        service = new CharacterVoiceRecognitionServiceImpl();
        service.base64Decoder = base64DecoderMock;
    }

    @Test
    void testVoiceRecognizeValidInput() throws IOException {

        JsonMapper objectMapper = JsonMapper.builder().build();
        SoundRequestDTO requestDTO = objectMapper.readValue(new File("/Users/gurki/Documents/intellij-workspace/multiLinguify_Backend/src/main/resources/testData/SampleSoundRequestDTO.json"), SoundRequestDTO.class);
        System.out.println(requestDTO.toString());
        ByteString expectedAudioBytes = ByteString.copyFrom(Base64.getDecoder().decode(requestDTO.getEncodedAudio()));
        // Setup the test input
//        String encodedAudio = "valid-base64-encoded-audio";
//        SoundRequestDTO requestDTO = new SoundRequestDTO();
//        requestDTO.setEncodedAudio(encodedAudio);
//        String languageCode = "en-US";
//        ByteString audioBytes = ByteString.copyFromUtf8("fake-audio-bytes");

        // Mock Base64Decoder behavior
        when(base64DecoderMock.stringDecoder(anyString())).thenReturn(expectedAudioBytes);

        // Mock Speech Recognition API responses
        SpeechRecognitionAlternative alternative = SpeechRecognitionAlternative.newBuilder()
                                                                               .setTranscript("ਊੜਾ")
                                                                               .setConfidence(0.9f)
                                                                               .build();
        SpeechRecognitionResult result = SpeechRecognitionResult.newBuilder().addAlternatives(alternative).build();
        RecognizeResponse response = RecognizeResponse.newBuilder().addResults(result).build();

        // Mock the SpeechClient's recognize method
        when(speechClientMock.recognize(any(RecognitionConfig.class), any(RecognitionAudio.class)))
                .thenReturn(response);

        // Execute the method
        SoundResponseDTO responseDTO = service.voiceRecognize(requestDTO, "punjabi");

        // Validate the results
        assertNotNull(responseDTO);
        assertEquals("ਊੜਾ", responseDTO.getCharacter());
//        assertEquals(0.9d, responseDTO.getPercentageAccuracy());
        assertEquals("", responseDTO.getError());
    }






    @Test
    void testVoiceRecognizeInvalidAudio() {
        // Setup the test input with an invalid base64 string
        String invalidEncodedAudio = "invalid-base64-audio";
        SoundRequestDTO requestDTO = new SoundRequestDTO();
        requestDTO.setEncodedAudio(invalidEncodedAudio);

        // Mock Base64Decoder to return null (invalid decoding)
        when(base64DecoderMock.stringDecoder(anyString())).thenReturn(null);

        // Execute the method
        SoundResponseDTO responseDTO = service.voiceRecognize(requestDTO, "english");

        // Validate the results
        assertNotNull(responseDTO);
        assertEquals("", responseDTO.getCharacter());
        assertEquals(0.0d, responseDTO.getPercentageAccuracy());
        assertEquals("Image Sent is not base 64", responseDTO.getError());
    }

    @Test
    void testTranscriptMatchesSpokenForms() {
        assertEquals(true, CharacterVoiceRecognitionServiceImpl.transcriptMatches(
                "ay", "A", Arrays.asList("ay", "a")));
        assertEquals(false, CharacterVoiceRecognitionServiceImpl.transcriptMatches(
                "bee", "A", Arrays.asList("ay", "a")));
        assertEquals(true, CharacterVoiceRecognitionServiceImpl.transcriptMatches(
                "double you", "W", Arrays.asList("double you")));
        assertEquals(true, CharacterVoiceRecognitionServiceImpl.transcriptMatches(
                "का.", "क", Arrays.asList("का", "क")));
        assertEquals(true, CharacterVoiceRecognitionServiceImpl.transcriptMatches(
                "ਕੱਕਾ", "ਕ", Arrays.asList("ਕੱਕਾ", "ਕ")));
        assertEquals("latest_short", CharacterVoiceRecognitionServiceImpl.speechModel("en-US"));
        assertEquals("latest_short", CharacterVoiceRecognitionServiceImpl.speechModel("hi-IN"));
        assertEquals("default", CharacterVoiceRecognitionServiceImpl.speechModel("pa-Guru-IN"));
        assertEquals(16000, CharacterVoiceRecognitionServiceImpl.sampleRate(
                RecognitionConfig.AudioEncoding.AMR_WB, 44100));
        assertEquals(1, CharacterVoiceRecognitionServiceImpl.channelCount(
                RecognitionConfig.AudioEncoding.AMR_WB, 2));
    }


}
