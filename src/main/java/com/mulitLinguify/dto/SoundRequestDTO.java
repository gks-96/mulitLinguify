package com.mulitLinguify.dto;

import lombok.Getter;
import lombok.Setter;

import java.util.List;

@Getter
@Setter
public class SoundRequestDTO {

    private String encodedAudio;

    private String expectedCharacter;

    private List<String> spokenForms;

    private String audioEncoding;

    private Integer sampleRateHertz;

    private Integer audioChannelCount;
}
