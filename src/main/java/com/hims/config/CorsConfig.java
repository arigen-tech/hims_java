package com.hims.config;

import java.nio.file.Path;
import java.util.Arrays;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class CorsConfig implements WebMvcConfigurer {

    private final String[] allowedOrigins;
    private final String[] socketOrigins;
    private final boolean wildcard;
    private final String uploadLocation;

    public CorsConfig(@Value("${HIMS_ALLOWED_ORIGINS:}") String origins,
                      @Value("${HIMS_SOCKET_ORIGINS:}") String socketAllowlist,
                      @Value("${upload.image.path}") String uploadPath,
                      Environment environment) {
        wildcard = origins.trim().equals("*");
        if (wildcard) {
            var profiles = Arrays.asList(environment.getActiveProfiles());
            if (!profiles.contains("uat") || !profiles.stream().allMatch(p -> p.equals("uat") || p.equals("docker"))) {
                throw new IllegalArgumentException("Wildcard CORS is restricted to UAT");
            }
            allowedOrigins = new String[]{"*"};
            socketOrigins = explicitOrigins(socketAllowlist);
        } else {
            allowedOrigins = explicitOrigins(origins);
            socketOrigins = allowedOrigins;
        }
        String directoryUri = Path.of(uploadPath).toAbsolutePath().normalize().toUri().toString();
        uploadLocation = directoryUri.endsWith("/") ? directoryUri : directoryUri + "/";
    }

    private static String[] explicitOrigins(String origins) {
        String[] values = Arrays.stream(origins.split(","))
                .map(String::trim)
                .filter(origin -> !origin.isEmpty())
                .toArray(String[]::new);
        if (Arrays.stream(values).anyMatch(origin -> origin.contains("*") || origin.equals("null"))) {
            throw new IllegalArgumentException("Expected explicit browser origins");
        }
        return values;
    }

    String[] socketOrigins() {
        return socketOrigins.clone();
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        if (wildcard) {
            registry.addMapping("/ws/**")
                    .allowedOrigins(socketOrigins)
                    .allowedMethods("GET", "POST", "OPTIONS")
                    .allowCredentials(true);
        }
        registry
                .addMapping("/**")
                .allowedOrigins(allowedOrigins)
                .allowedMethods("GET", "POST", "PUT", "DELETE", "OPTIONS")
                .allowedHeaders("*")
                .exposedHeaders("Authorization")
                .allowCredentials(!wildcard)
                .maxAge(3600);
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("some/path/*.html")
                .addResourceLocations("/public/");
        registry.addResourceHandler("/uploads/**")
                .addResourceLocations(uploadLocation);
    }
}
