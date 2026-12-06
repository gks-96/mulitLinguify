package com.mulitLinguify.controller;

import com.google.protobuf.ByteString;
import com.mulitLinguify.controller.implementation.CharacterVoiceRecognitionControllerImpl;
import com.mulitLinguify.dto.SoundRequestDTO;
import com.mulitLinguify.dto.SoundResponseDTO;
import com.mulitLinguify.service.contracts.CharacterVoiceRecognitionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

import java.io.File;
import java.io.IOException;
import java.util.Base64;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(CharacterVoiceRecognitionControllerImpl.class)
public class CharacterVoiceControllerImplTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private CharacterVoiceRecognitionService<SoundResponseDTO, SoundRequestDTO> characterVoiceRecognitionService;

    private JsonMapper objectMapper;

    SoundRequestDTO requestDTO ;
    @BeforeEach
    public void setup() throws IOException {

    }

    @Test
    void testVoiceControllerSuccess() throws Exception {
        // Mock input and expected error response
        //        SoundRequestDTO requestDTO = new SoundRequestDTO();
        //        requestDTO.setEncodedAudio("invalid-base64-audio");
        String lang = "punjabi";

        JsonMapper objectMapper = JsonMapper.builder().build();
        SoundRequestDTO requestDTO = objectMapper.readValue(new File("/Users/gurki/Documents/intellij-workspace/multiLinguify_Backend/src/main/resources/testData/SampleSoundRequestDTO.json"), SoundRequestDTO.class);
        System.out.println(requestDTO.toString());
        ByteString expectedAudioBytes = ByteString.copyFrom(Base64.getDecoder().decode(requestDTO.getEncodedAudio()));


        SoundResponseDTO expectedResponseDTO = new SoundResponseDTO();
        expectedResponseDTO.setCharacter("ਊੜਾ");
        expectedResponseDTO.setPercentageAccuracy(0.9d);
        expectedResponseDTO.setError("");

        // Mock the service behavior
        when(characterVoiceRecognitionService.voiceRecognize(any(SoundRequestDTO.class), eq(lang)))
                .thenReturn(expectedResponseDTO);


//        requestDTO.setEncodedAudio("sd" + requestDTO.getEncodedAudio());
        // Convert requestDTO to JSON string
        String requestJson = objectMapper.writeValueAsString(requestDTO);

        // Perform the POST request
        mockMvc.perform(post("/multilinguify/lang/punjabi/validate/audio")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(requestJson))
               .andExpect(status().isOk());
        //               .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        //               .andExpect(content().json(objectMapper.writeValueAsString(errorResponseDTO)));
    }
    @Test
    void testVoiceControllerError() throws Exception {
        // Mock input and expected error response
//        SoundRequestDTO requestDTO = new SoundRequestDTO();
//        requestDTO.setEncodedAudio("invalid-base64-audio");
        String lang = "punjabi";

        JsonMapper objectMapper = JsonMapper.builder().build();
        SoundRequestDTO requestDTO = objectMapper.readValue(new File("/Users/gurki/Documents/intellij-workspace/multiLinguify_Backend/src/main/resources/testData/SampleSoundRequestDTO.json"), SoundRequestDTO.class);
        System.out.println(requestDTO.toString());
        ByteString expectedAudioBytes = ByteString.copyFrom(Base64.getDecoder().decode(requestDTO.getEncodedAudio()));


        SoundResponseDTO errorResponseDTO = new SoundResponseDTO();
        errorResponseDTO.setCharacter("");
        errorResponseDTO.setPercentageAccuracy(0.0);
        errorResponseDTO.setError("Invalid audio");

        // Mock the service behavior
        when(characterVoiceRecognitionService.voiceRecognize(any(SoundRequestDTO.class), eq(lang)))
                .thenReturn(errorResponseDTO);


        requestDTO.setEncodedAudio("sd" + requestDTO.getEncodedAudio());
        // Convert requestDTO to JSON string
        String requestJson = objectMapper.writeValueAsString(requestDTO);

        // Perform the POST request
        mockMvc.perform(post("/multilinguify/lang/punjabi/validate/audio")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(requestJson))
               .andExpect(status().isBadRequest());
//               .andExpect(content().contentType(MediaType.APPLICATION_JSON))
//               .andExpect(content().json(objectMapper.writeValueAsString(errorResponseDTO)));
    }
}
