package com.mulitLinguify.utilities;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class WebCorsConfig implements WebMvcConfigurer {

    private final String allowedOrigin;

    public WebCorsConfig(
            @Value("${multilinguify.cors.allowed-origin:}") String allowedOrigin) {
        this.allowedOrigin = allowedOrigin;
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        if (allowedOrigin == null || allowedOrigin.isBlank()) {
            return;
        }
        registry.addMapping("/multilinguify/**")
                .allowedOrigins(allowedOrigin)
                .allowedMethods("POST", "OPTIONS")
                .allowedHeaders("Content-Type");
    }
}
