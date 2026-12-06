package com.mulitLinguify.scoring;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import jakarta.annotation.PreDestroy;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.FloatBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

@Component
public class OnnxLetterClassifier implements LetterClassifier, AutoCloseable {

    private final OrtEnvironment environment;
    private final Map<String, CourseModel> models;
    private boolean closed;

    public OnnxLetterClassifier() throws IOException, OrtException {
        environment = OrtEnvironment.getEnvironment();
        Map<String, CourseModel> loaded = new LinkedHashMap<>();
        for (String course : new String[]{"english", "punjabi", "hindi"}) {
            loaded.put(course, load(course));
        }
        models = Map.copyOf(loaded);
    }

    @Override
    public LetterPrediction predict(String course, byte[] png) throws IOException {
        CourseModel model = models.get(course);
        if (model == null) {
            throw new IllegalArgumentException("Unsupported course");
        }
        float[] input = LetterImagePreprocessor.toModelInput(png);
        if (input == null) {
            return null;
        }
        long[] shape = {1, 3, LetterImagePreprocessor.SIZE, LetterImagePreprocessor.SIZE};
        try (OnnxTensor tensor = OnnxTensor.createTensor(environment, FloatBuffer.wrap(input), shape)) {
            float[] logits;
            synchronized (model.session) {
                try (OrtSession.Result result = model.session.run(Collections.singletonMap("input", tensor))) {
                    logits = logits(result.get(0).getValue());
                }
            }
            if (logits.length != model.labels.length) {
                throw new IOException("Model output does not match the letter list");
            }
            int top = argMax(logits);
            return new LetterPrediction(model.labels[top], probability(logits, top));
        } catch (OrtException ex) {
            throw new IOException("Letter model failed", ex);
        }
    }

    @Override
    @PreDestroy
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        for (CourseModel model : models.values()) {
            try {
                model.session.close();
            } catch (OrtException ignored) {
                // The process is shutting down.
            }
        }
    }

    private CourseModel load(String course) throws IOException, OrtException {
        ClassPathResource modelFile = new ClassPathResource("models/" + course + ".onnx");
        ClassPathResource labelFile = new ClassPathResource("models/" + course + ".labels.txt");
        if (!modelFile.exists() || !labelFile.exists()) {
            throw new IOException("Missing letter model for " + course);
        }
        String[] labels = new String(labelFile.getContentAsByteArray(), StandardCharsets.UTF_8)
                .replace("\uFEFF", "")
                .lines()
                .map(String::trim)
                .filter(line -> !line.isEmpty())
                .toArray(String[]::new);
        OrtSession.SessionOptions options = new OrtSession.SessionOptions();
        options.setIntraOpNumThreads(1);
        options.setInterOpNumThreads(1);
        OrtSession session = environment.createSession(modelFile.getContentAsByteArray(), options);
        options.close();
        return new CourseModel(session, labels);
    }

    static float[] logits(Object value) throws IOException {
        if (value instanceof float[][] matrix) {
            return matrix[0];
        }
        if (value instanceof float[] vector) {
            return vector;
        }
        throw new IOException("Unexpected model output " + value.getClass().getName());
    }

    static int argMax(float[] logits) {
        int top = 0;
        for (int i = 1; i < logits.length; i++) {
            if (logits[i] > logits[top]) {
                top = i;
            }
        }
        return top;
    }

    static double probability(float[] logits, int index) {
        double max = logits[index];
        for (float logit : logits) {
            max = Math.max(max, logit);
        }
        double sum = 0;
        for (float logit : logits) {
            sum += Math.exp(logit - max);
        }
        return Math.exp(logits[index] - max) / sum;
    }

    private record CourseModel(OrtSession session, String[] labels) {
    }
}
