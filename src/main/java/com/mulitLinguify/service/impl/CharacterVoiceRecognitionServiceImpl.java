package com.mulitLinguify.service.impl;

import com.google.cloud.speech.v1.*;
import com.google.protobuf.ByteString;
import com.mulitLinguify.dto.SoundRequestDTO;
import com.mulitLinguify.dto.SoundResponseDTO;
import com.mulitLinguify.dto.WriteResponseDTO;
import com.mulitLinguify.service.contracts.CharacterVoiceRecognitionService;
import com.mulitLinguify.utilities.Base64Decoder;
import com.mulitLinguify.utilities.GcpCredentials;
import com.mulitLinguify.utilities.LanguageMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

@Service
public class CharacterVoiceRecognitionServiceImpl implements CharacterVoiceRecognitionService<SoundResponseDTO, SoundRequestDTO> {

//    @Autowired
//    private CredentialsProvider credentialsProvider;
//
//    private SpeechSettings settings = null;
//
//    @PostConstruct
//    public void initialize() throws IOException{
//        settings = SpeechSettings.newBuilder().setCredentialsProvider(credentialsProvider).build();
//    }
//     public String recognizeVoice(String encodedString,String language) throws IOException
//     {
//
////            System.out.println("encoded file inside recognize Voice  "+ encodedString);
////            GoogleCredentials credentials = GoogleCredentialsLoader.getCredentials();
//
//            String characterRecognized = null ;
//         String languageCode = LanguageMapper.getLanguage(language);
////         try (SpeechClient speechClient = SpeechClient.create(settings))
//         try (SpeechClient speechClient = SpeechClient.create())
//           {
//               System.out.println("client created succesfully" );
//               // The path to the audio file to transcribe
////               String fileName = "/Users/gurki/Documents/intellij-workspace/punjabiLanguage/src/main/resources/sampleSounds/punjabiAudioSpeech.wav";
//               byte[] decodedAudio = Base64.getDecoder().decode(encodedString);
//               //        String decodedString = new String(decodedBytesCorrectImage);
//               //        String decodedString = new String(encodedString);
////               ByteString imgBytes = ByteString.copyFrom(decodedBytesCorrectImage) ;
////               Path path = Paths.get(fileName);
////               byte[] data = Files.readAllBytes(path);
//               ByteString audioBytes = ByteString.copyFrom(decodedAudio);
////               System.out.println("audio bytes +" + audioBytes);
//               // Builds the sync recognize request
//               RecognitionConfig config =
//                       RecognitionConfig.newBuilder()
//                                        .setEncoding(RecognitionConfig.AudioEncoding.LINEAR16)
//                                        .setSampleRateHertz(44100)
//                                        .setLanguageCode(languageCode)
//                                        .setModel("command_and_search")
//                                        .setAudioChannelCount(2)
//                                        .build();
//
//               RecognitionAudio audio = RecognitionAudio.newBuilder().setContent(audioBytes).build();
//
//               // Performs speech recognition on the audio file
//               RecognizeResponse response = speechClient.recognize(config, audio);
//               List<SpeechRecognitionResult> results = response.getResultsList();
//               System.out.println("result is " + results.size());
//               for (SpeechRecognitionResult result : results) {
//                   // There can be several alternative transcripts for a given chunk of speech. Just use the
//                   // first (most likely) one here.
//                   SpeechRecognitionAlternative alternative = result.getAlternativesList().get(0);
//                   characterRecognized = alternative.getTranscript();
//                   System.out.println("Transcription " + alternative.toString());
//                   System.out.printf("Transcription: %s%n", alternative.getTranscript());
//                   break;
//               }
//           }
//         return characterRecognized;
//     }


    @Autowired
    Base64Decoder base64Decoder;
    @Override
    public SoundResponseDTO voiceRecognize(SoundRequestDTO soundRequestDTO , String language) {
        String encodedAudio = soundRequestDTO.getEncodedAudio();
        SoundResponseDTO soundResponseDTO = new SoundResponseDTO();
        String languageCode = LanguageMapper.getLanguage(language);
        ByteString audioBytes = base64Decoder.stringDecoder(encodedAudio);
        if ( audioBytes == null)
        {
            return new SoundResponseDTO("", 0.0d, "Image Sent is not base 64");
        }

        RecognitionConfig.AudioEncoding encoding = audioEncoding(soundRequestDTO.getAudioEncoding());
        if (encoding == null)
        {
            return new SoundResponseDTO("", 0.0d, "Audio encoding is not supported");
        }

        RecognitionConfig.Builder configBuilder = RecognitionConfig.newBuilder()
                .setEncoding(encoding)
                .setSampleRateHertz(sampleRate(encoding, soundRequestDTO.getSampleRateHertz()))
                .setLanguageCode(languageCode)
                .setModel(speechModel(languageCode))
                .setAudioChannelCount(channelCount(encoding, soundRequestDTO.getAudioChannelCount()))
                .setMaxAlternatives(5);

        List<String> hints = hintPhrases(soundRequestDTO.getExpectedCharacter(), soundRequestDTO.getSpokenForms());
        if (!hints.isEmpty())
        {
            configBuilder.addSpeechContexts(SpeechContext.newBuilder()
                    .addAllPhrases(hints)
                    .setBoost(10f)
                    .build());
        }

        try (SpeechClient speechClient = SpeechClient.create(SpeechSettings.newBuilder()
                .setCredentialsProvider(GcpCredentials.provider())
                .build()))
        {
            RecognitionAudio audio = RecognitionAudio.newBuilder().setContent(audioBytes).build();
            RecognizeResponse response = speechClient.recognize(configBuilder.build(), audio);
            List<SpeechRecognitionResult> results = response.getResultsList();
            if (results.isEmpty())
            {
                soundResponseDTO.setCharacter("");
                soundResponseDTO.setPercentageAccuracy(0d);
                soundResponseDTO.setError("Speech was not recognized");
                return soundResponseDTO;
            }
            applyTranscript(soundResponseDTO, results, soundRequestDTO.getExpectedCharacter(), soundRequestDTO.getSpokenForms());
        } catch (Exception e)
        {
            soundResponseDTO.setCharacter("");
            soundResponseDTO.setPercentageAccuracy(0d);
            soundResponseDTO.setError(e.getMessage() == null ? "Speech recognition failed" : e.getMessage());
        }

        return soundResponseDTO;
    }

    static String speechModel(String languageCode) {
        // v1 latest_short covers short English and Hindi utterances.
        // Punjabi (pa-Guru-IN) is not listed for that model, so it stays on default.
        if ("pa-Guru-IN".equals(languageCode))
        {
            return "default";
        }
        return "latest_short";
    }

    static RecognitionConfig.AudioEncoding audioEncoding(String name) {
        if (name == null || name.isBlank())
        {
            return RecognitionConfig.AudioEncoding.LINEAR16;
        }
        if ("LINEAR16".equals(name))
        {
            return RecognitionConfig.AudioEncoding.LINEAR16;
        }
        if ("AMR_WB".equals(name))
        {
            return RecognitionConfig.AudioEncoding.AMR_WB;
        }
        return null;
    }

    static int sampleRate(RecognitionConfig.AudioEncoding encoding, Integer requested) {
        if (encoding == RecognitionConfig.AudioEncoding.AMR_WB)
        {
            return 16000;
        }
        if (requested == null || requested <= 0)
        {
            return 44100;
        }
        return requested;
    }

    static int channelCount(RecognitionConfig.AudioEncoding encoding, Integer requested) {
        if (encoding == RecognitionConfig.AudioEncoding.AMR_WB)
        {
            return 1;
        }
        if (requested == null || requested <= 0)
        {
            return 2;
        }
        return requested;
    }

    static List<String> hintPhrases(String expectedCharacter, List<String> spokenForms) {
        Set<String> phrases = new LinkedHashSet<>();
        addHint(phrases, expectedCharacter);
        if (spokenForms != null)
        {
            for (String phrase : spokenForms)
            {
                addHint(phrases, phrase);
            }
        }
        return new ArrayList<>(phrases);
    }

    private static void addHint(Set<String> phrases, String phrase) {
        if (phrase == null)
        {
            return;
        }
        String trimmed = phrase.trim();
        if (!trimmed.isEmpty())
        {
            phrases.add(trimmed);
        }
    }

    static void applyTranscript(SoundResponseDTO soundResponseDTO,
                                List<SpeechRecognitionResult> results,
                                String expectedCharacter,
                                List<String> spokenForms) {
        SpeechRecognitionAlternative first = null;
        boolean gradeAgainstLetter = expectedCharacter != null && !expectedCharacter.isBlank();
        for (SpeechRecognitionResult result : results)
        {
            for (SpeechRecognitionAlternative alternative : result.getAlternativesList())
            {
                if (first == null)
                {
                    first = alternative;
                }
                if (gradeAgainstLetter && transcriptMatches(alternative.getTranscript(), expectedCharacter, spokenForms))
                {
                    soundResponseDTO.setCharacter(expectedCharacter);
                    soundResponseDTO.setPercentageAccuracy(scoreForMatch(alternative.getConfidence()));
                    soundResponseDTO.setError("");
                    return;
                }
            }
        }

        if (first == null)
        {
            soundResponseDTO.setCharacter("");
            soundResponseDTO.setPercentageAccuracy(0d);
            soundResponseDTO.setError("Speech was not recognized");
            return;
        }

        String transcript = first.getTranscript() == null ? "" : first.getTranscript().trim();
        if (gradeAgainstLetter)
        {
            soundResponseDTO.setCharacter(transcript);
            soundResponseDTO.setPercentageAccuracy(0d);
            soundResponseDTO.setError("");
            return;
        }

        String firstWord = transcript.isEmpty() ? "" : transcript.split(" ")[0];
        soundResponseDTO.setCharacter(firstWord);
        soundResponseDTO.setPercentageAccuracy((double) first.getConfidence());
        soundResponseDTO.setError("");
    }

    static boolean transcriptMatches(String transcript, String expectedCharacter, List<String> spokenForms) {
        String heard = normalizeTranscript(transcript);
        if (heard.isEmpty())
        {
            return false;
        }
        String firstWord = heard.split(" ")[0];
        List<String> candidates = hintPhrases(expectedCharacter, spokenForms);
        for (String candidate : candidates)
        {
            String expected = normalizeTranscript(candidate);
            if (expected.isEmpty())
            {
                continue;
            }
            if (heard.equals(expected) || firstWord.equals(expected) || heard.startsWith(expected + " "))
            {
                return true;
            }
        }
        return false;
    }

    static String normalizeTranscript(String value) {
        if (value == null)
        {
            return "";
        }
        String normalized = Normalizer.normalize(value, Normalizer.Form.NFC);
        normalized = normalized.replaceAll("\\p{P}+", " ");
        return normalized.toLowerCase(Locale.ROOT).trim().replaceAll("\\s+", " ");
    }

    static double scoreForMatch(float confidence) {
        // latest_short returns a confidence value that is not a real score, often 0.
        if (confidence > 0f)
        {
            return confidence;
        }
        return 1.0d;
    }

    private static RecognitionConfig preparingSendRequest(String languageCode) {
        return RecognitionConfig.newBuilder()
                                .setEncoding(RecognitionConfig.AudioEncoding.LINEAR16)
                                .setSampleRateHertz(44100)
                                .setLanguageCode(languageCode)
                                .setModel("command_and_search")
                                .setAudioChannelCount(2)
                                .build();
    }

    private static void populateResponse(SpeechRecognitionResult result,SoundResponseDTO soundResponseDTO) {
        String characterRecognized;

        SpeechRecognitionAlternative alternative = result.getAlternativesList().get(0);

//        characterRecognized = alternative.getTranscript();
        soundResponseDTO.setCharacter(alternative.getTranscript().split(" ")[0]);
        soundResponseDTO.setPercentageAccuracy(alternative.getConfidence()+0d);
//        soundResponseDTO.setError("");
//                System.out.println("Transcription " + alternative.toString());
//        System.out.printf("Transcription: %s%n", alternative.getTranscript());
//        System.out.println("");
    }
}
