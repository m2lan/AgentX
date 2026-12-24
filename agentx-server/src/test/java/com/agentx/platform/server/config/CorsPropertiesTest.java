package com.agentx.platform.server.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CorsPropertiesTest {

    @Test
    void normalizesExactOriginsDeduplicatesAndDropsBlankPlaceholders() {
        CorsProperties properties = new CorsProperties();
        properties.setAllowedOrigins(List.of(
            " https://embed.example.test/ ",
            "http://localhost:3000",
            "HTTPS://Embed.Example.Test",
            ""
        ));

        assertEquals(
            List.of("https://embed.example.test", "http://localhost:3000"),
            properties.normalizedAllowedOrigins());
    }

    @Test
    void rejectsWildcardsPathsAndNonHttpOrigins() {
        for (String invalid : List.of(
            "*",
            "https://*.example.test",
            "https://embed.example.test/app",
            "ftp://embed.example.test",
            "https://user:pass@embed.example.test",
            "https://embed.example.test?x=1"
        )) {
            CorsProperties properties = new CorsProperties();
            properties.setAllowedOrigins(List.of(invalid));
            assertThrows(IllegalArgumentException.class, properties::normalizedAllowedOrigins, invalid);
        }
    }

    @Test
    void bindsCommaSeparatedEnvironmentStyleOrigins() {
        CorsProperties properties = new Binder(new MapConfigurationPropertySource(Map.of(
            "agentx.cors.allowed-origins", "https://embed.example.test,http://localhost:3000")))
            .bind("agentx.cors", CorsProperties.class)
            .get();

        assertEquals(2, properties.normalizedAllowedOrigins().size());
        assertTrue(properties.normalizedAllowedOrigins().contains("http://localhost:3000"));
    }
}
