# Multilinguify scoring service

This is the Spring Boot service that scores a Multilinguify practice attempt. The Expo app is a separate repository. This service exposes two POST endpoints and does not store drawings or recordings.

The public base URL is `https://multilinguify-tkbdrbegdq-uc.a.run.app/multilinguify/lang/`. A redeploy of the same Cloud Run service keeps that host.

## What the app calls

```mermaid
flowchart LR
  app[Expo app]
  write[POST /validate/write]
  audio[POST /validate/audio]
  model[ONNX letter model]
  speech[Cloud Speech-to-Text]
  app --> write
  app --> audio
  write --> model
  audio --> speech
```

`{lang}` is `english`, `punjabi`, or `hindi`.

| | Writing | Speaking |
| --- | --- | --- |
| Path | `/multilinguify/lang/{lang}/validate/write` | `/multilinguify/lang/{lang}/validate/audio` |
| Body | `drawnImage`, `expectedCharacter` | `encodedAudio`, `expectedCharacter`, `spokenForms`, `audioEncoding`, `sampleRateHertz`, `audioChannelCount` |
| Success | The predicted letter and a probability from 0 to 1 | The expected letter and a score from 0 to 1 when the transcript matches |
| Failure | HTTP 400 and an `error` string | HTTP 400 and an `error` string |

Both responses use `character`, `percentageAccuracy`, and `error`. The app multiplies `percentageAccuracy` by 100 for the banner.

## Writing

```mermaid
flowchart TD
  request[Base64 PNG plus the letter on screen] --> decode[Decode the image]
  decode --> model[Course model: english, punjabi, or hindi]
  model --> crop[Crop the ink, place it on a white square, resize to 128 by 128]
  crop --> predict[Top predicted letter]
  predict --> match{Same letter as expected?}
  match -->|yes| score[percentageAccuracy is that class probability]
  match -->|no| zero[percentageAccuracy is 0]
```

The models are `src/main/resources/models/english.onnx`, `punjabi.onnx`, and `hindi.onnx`, with a label file for each course. A missing or invalid image returns `Image Sent is not base 64`. A missing `expectedCharacter` returns `Expected character is missing`. An unknown `{lang}` returns `Unsupported course`. No ink returns `Character is not recognized`.

A confident wrong letter scores 0, so it cannot pass as the practice character.

## Speaking

```mermaid
flowchart TD
  request[Base64 audio plus the letter and spoken forms] --> decode[Decode the audio]
  decode --> map[Map the course to a Speech language]
  map --> recognize[Speech-to-Text]
  recognize --> hit{Transcript matches the letter or a spoken form?}
  hit -->|yes| score[Return the expected letter]
  hit -->|no| zero[percentageAccuracy is 0]
  recognize --> empty[No transcript: Speech was not recognized]
```

`LanguageMapper` sends `en-US`, `pa-Guru-IN`, or `hi-IN`. English and Hindi use the `latest_short` model. Punjabi stays on `default`, because `latest_short` is not available for `pa-Guru-IN`.

`LINEAR16` defaults to 44100 Hz and 2 channels. `AMR_WB` is forced to 16000 Hz and 1 channel. The spoken forms are sent as speech hints. A matching transcript with no usable confidence is scored 1.0, because `latest_short` often returns 0. A transcript that does not match the practice letter is scored 0.

## Request path

```mermaid
flowchart TD
  controller[Controller] --> service[Service]
  service --> decoder[Base64Decoder]
  service --> writeModel[OnnxLetterClassifier]
  service --> speechClient[Speech client]
  speechClient --> credentials[GcpCredentials]
  speechClient --> languages[LanguageMapper]
```

`WebCorsConfig` allows `POST` and `OPTIONS` on `/multilinguify/**` from `https://multilinguify-web-tkbdrbegdq-uc.a.run.app`, with the `Content-Type` header. The phone app does not send that browser preflight.

## Run it locally

Use Java 17.

```bash
cp config/local.properties.example config/local.properties
./mvnw spring-boot:run
```

Set `spring.cloud.gcp.credentials.location` in `config/local.properties` to a service-account JSON key for the `multilinguify` project. That file is gitignored. Speech uses it on the first recognize call. Restart the process after the key path changes. Writing does not call Google.

The service listens on port 8080 unless `PORT` is set.

```bash
./mvnw test
```

## Deploy

A git push does not update Cloud Run. From this directory:

```bash
gcloud run deploy multilinguify \
  --project=multilinguify \
  --region=us-central1 \
  --source . \
  --service-account=multilinguify-1@multilinguify.iam.gserviceaccount.com \
  --allow-unauthenticated \
  --max-instances=2 \
  --concurrency=20 \
  --cpu=1 \
  --memory=2Gi \
  --cpu-boost \
  --timeout=120 \
  --port=8080
```

The image is built from `Dockerfile`. ONNX Runtime allocates memory outside the Java heap, so the service uses 2Gi and the heap is capped at 60 percent of the container. The JSON key is not copied into the image. On Cloud Run, Speech uses the runtime service account.

## Working demo

These recordings show the app that calls this service.

https://github.com/gks-96/mulitLinguify/assets/69946546/4db1a620-7aa8-40ea-8854-2103c02eaae4

https://github.com/gks-96/mulitLinguify/assets/69946546/e4150f73-f23a-484b-8e73-ade8ebd97fc0
