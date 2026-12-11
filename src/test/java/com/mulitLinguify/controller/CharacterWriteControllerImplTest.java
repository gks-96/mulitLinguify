package com.mulitLinguify.controller;

import com.mulitLinguify.controller.implementation.CharacterWriteRecognitionControllerImpl;
import com.mulitLinguify.dto.*;
import com.mulitLinguify.service.contracts.CharacterWriteRecognitionService;
import com.mulitLinguify.storage.DrawingArchive;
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

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(CharacterWriteRecognitionControllerImpl.class)
public class CharacterWriteControllerImplTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private CharacterWriteRecognitionService<WriteResponseDTO, WriteRequestDTO> characterWriteRecognitionService;

    @MockitoBean
    private DrawingArchive drawingArchive;

    private JsonMapper objectMapper;

    SoundRequestDTO requestDTO ;
    @BeforeEach
    public void setup() throws IOException {

    }

    @Test
    void testWriteControllerSuccess() throws Exception {
        // Mock input and expected error response
        //        SoundRequestDTO requestDTO = new SoundRequestDTO();
        //        requestDTO.setEncodedAudio("invalid-base64-audio");
        String lang = "punjabi";

        JsonMapper objectMapper = JsonMapper.builder().build();
        WriteRequestDTO requestDTO = objectMapper.readValue(new File("/Users/gurki/Documents/intellij-workspace/multiLinguify_Backend/src/main/resources/testData/SampleWriteRequestDTO.json"), WriteRequestDTO.class);
        System.out.println(requestDTO.toString());


        WriteResponseDTO writeResponseDTO = new WriteResponseDTO();
        writeResponseDTO.setCharacter("म");
        writeResponseDTO.setPercentageAccuracy(0.9d);
        writeResponseDTO.setError("");

        // Mock the service behavior
        when(characterWriteRecognitionService.writerecognize(any(WriteRequestDTO.class), eq(lang)))
                .thenReturn(writeResponseDTO);


        //        requestDTO.setEncodedAudio("sd" + requestDTO.getEncodedAudio());
        // Convert requestDTO to JSON string
        String requestJson = objectMapper.writeValueAsString(requestDTO);

        // Perform the POST request
        mockMvc.perform(post("/multilinguify/lang/punjabi/validate/write")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(requestJson))
               .andExpect(status().isOk());
        //               .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        //               .andExpect(content().json(objectMapper.writeValueAsString(errorResponseDTO)));
    }

    @Test
    void testWriteControllerError() throws Exception {
        // Mock input and expected error response
        //        SoundRequestDTO requestDTO = new SoundRequestDTO();
        //        requestDTO.setEncodedAudio("invalid-base64-audio");
        String lang = "punjabi";

        JsonMapper objectMapper = JsonMapper.builder().build();
        WriteRequestDTO requestDTO = objectMapper.readValue(new File("/Users/gurki/Documents/intellij-workspace/multiLinguify_Backend/src/main/resources/testData/SampleWriteRequestDTO.json"), WriteRequestDTO.class);
        System.out.println(requestDTO.toString());


         requestDTO.setDrawnImage("noise" + requestDTO.getDrawnImage());
        WriteResponseDTO writeResponseDTO = new WriteResponseDTO();
        writeResponseDTO.setCharacter("म");
        writeResponseDTO.setPercentageAccuracy(0.9d);
        writeResponseDTO.setError("Error");

        // Mock the service behavior
        when(characterWriteRecognitionService.writerecognize(any(WriteRequestDTO.class), eq(lang)))
                .thenReturn(writeResponseDTO);


        //        requestDTO.setEncodedAudio("sd" + requestDTO.getEncodedAudio());
        // Convert requestDTO to JSON string
        String requestJson = objectMapper.writeValueAsString(requestDTO);

        // Perform the POST request
        mockMvc.perform(post("/multilinguify/lang/punjabi/validate/write")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(requestJson))
               .andExpect(status().isBadRequest());
        //               .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        //               .andExpect(content().json(objectMapper.writeValueAsString(errorResponseDTO)));
    }
}
