package com.mulitLinguify.utilities;

import com.google.api.gax.core.FixedCredentialsProvider;
import com.google.auth.oauth2.GoogleCredentials;

import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;

/**
 * Loads the service-account key named by spring.cloud.gcp.credentials.location.
 * GOOGLE_APPLICATION_CREDENTIALS wins when it is set. When both are empty,
 * Application Default Credentials supply the Cloud Run runtime service account.
 * A set path still wins, so a laptop does not use the user login in Application
 * Default Credentials. Client.create() is not used.
 */
public final class GcpCredentials {

    private static final String PROPERTY = "spring.cloud.gcp.credentials.location";
    private static final String CLOUD_PLATFORM = "https://www.googleapis.com/auth/cloud-platform";
    private static volatile FixedCredentialsProvider provider;

    private GcpCredentials() {
    }

    public static FixedCredentialsProvider provider() throws IOException {
        FixedCredentialsProvider current = provider;
        if (current != null) {
            return current;
        }
        synchronized (GcpCredentials.class) {
            if (provider == null) {
                provider = FixedCredentialsProvider.create(load());
            }
            return provider;
        }
    }

    private static GoogleCredentials load() throws IOException {
        String path = System.getenv("GOOGLE_APPLICATION_CREDENTIALS");
        if (path == null || path.isBlank()) {
            path = propertyPath();
        }
        if (path == null || path.isBlank()) {
            return GoogleCredentials.getApplicationDefault().createScoped(List.of(CLOUD_PLATFORM));
        }
        try (InputStream in = new FileInputStream(path)) {
            return GoogleCredentials.fromStream(in).createScoped(List.of(CLOUD_PLATFORM));
        }
    }

    private static String propertyPath() throws IOException {
        Path localConfig = findLocalConfig();
        if (localConfig == null) {
            return null;
        }
        Properties properties = new Properties();
        try (InputStream in = Files.newInputStream(localConfig)) {
            properties.load(in);
        }
        return properties.getProperty(PROPERTY);
    }

    private static Path findLocalConfig() {
        Path dir = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        for (int i = 0; i < 4 && dir != null; i++) {
            Path candidate = dir.resolve("config").resolve("local.properties");
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
            dir = dir.getParent();
        }
        return null;
    }
}
