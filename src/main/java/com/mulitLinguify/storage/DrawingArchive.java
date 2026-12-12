package com.mulitLinguify.storage;

import com.google.cloud.storage.BlobId;
import com.google.cloud.storage.BlobInfo;
import com.google.cloud.storage.Storage;
import com.google.cloud.storage.StorageOptions;
import com.google.protobuf.ByteString;
import com.mulitLinguify.dto.WriteRequestDTO;
import com.mulitLinguify.utilities.Base64Decoder;
import com.mulitLinguify.utilities.GcpCredentials;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.text.Normalizer;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Saves a submitted canvas PNG to Cloud Storage. Scoring still returns when the upload fails.
 * An empty bucket name turns saving off.
 */
@Component
public class DrawingArchive {

    private static final Logger log = LoggerFactory.getLogger(DrawingArchive.class);
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmssX")
            .withZone(ZoneOffset.UTC);
    private static final int MAX_CODE_POINTS = 8;

    private final String bucket;
    private final Base64Decoder base64Decoder;
    private volatile Storage storage;

    @Autowired
    public DrawingArchive(
            @Value("${multilinguify.drawings.bucket:}") String bucket,
            Base64Decoder base64Decoder) {
        this.bucket = bucket == null ? "" : bucket.trim();
        this.base64Decoder = base64Decoder;
    }

    public void store(String course, WriteRequestDTO request) {
        if (bucket.isEmpty() || request == null) {
            return;
        }
        String writer = writerId(request.getWriter());
        String courseId = courseId(course);
        String letter = letter(request.getExpectedCharacter());
        if (writer.isEmpty() || courseId.isEmpty() || letter.isEmpty()) {
            return;
        }
        ByteString image = base64Decoder.stringDecoder(request.getDrawnImage());
        if (image == null || image.isEmpty()) {
            return;
        }
        try {
            Instant submittedAt = Instant.now();
            String id = UUID.randomUUID().toString().substring(0, 8);
            String mode = drawingMode(request.getMode());
            String name = objectName(courseId, writer, letter, submittedAt, id, mode);
            BlobInfo info = BlobInfo.newBuilder(BlobId.of(bucket, name))
                    .setContentType("image/png")
                    .setMetadata(Map.of(
                            "writer", writer,
                            "course", courseId,
                            "letter", letter,
                            "mode", mode,
                            "submittedAt", submittedAt.toString()))
                    .build();
            client().create(info, image.toByteArray());
            log.info("Saved drawing {}", name);
        } catch (Exception ex) {
            log.warn("Could not save drawing for {} {}", writer, letter, ex);
        }
    }

    static String objectName(String course, String writer, String letter, Instant submittedAt, String id, String mode) {
        String code = letter.codePoints()
                .mapToObj(cp -> String.format("%04X", cp))
                .collect(Collectors.joining("-"));
        String place = "trace".equals(mode) ? writer + "/trace" : writer;
        return course + "/" + place + "/" + code + "/" + STAMP.format(submittedAt) + "-" + id + ".png";
    }

    static String drawingMode(String raw) {
        if (raw != null && "trace".equalsIgnoreCase(raw.trim())) {
            return "trace";
        }
        return "freehand";
    }

    static String writerId(String raw) {
        return token(raw);
    }

    static String courseId(String raw) {
        return token(raw);
    }

    static String letter(String raw) {
        if (raw == null) {
            return "";
        }
        String value = Normalizer.normalize(raw.trim(), Normalizer.Form.NFC);
        if (value.isEmpty() || value.codePointCount(0, value.length()) > MAX_CODE_POINTS) {
            return "";
        }
        return value;
    }

    private static String token(String raw) {
        if (raw == null) {
            return "";
        }
        String value = raw.trim().toLowerCase(Locale.ROOT);
        if (!value.matches("[a-z0-9_-]{1,32}")) {
            return "";
        }
        return value;
    }

    private Storage client() throws java.io.IOException {
        Storage current = storage;
        if (current != null) {
            return current;
        }
        synchronized (this) {
            if (storage == null) {
                storage = StorageOptions.newBuilder()
                        .setProjectId("multilinguify")
                        .setCredentials(GcpCredentials.provider().getCredentials())
                        .build()
                        .getService();
            }
            return storage;
        }
    }
}
