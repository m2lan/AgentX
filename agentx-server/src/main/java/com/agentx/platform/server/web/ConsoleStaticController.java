package com.agentx.platform.server.web;

import com.agentx.platform.server.config.ConsoleProperties;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;

/**
 * Serves the built console static bundle from a deployment-configured local
 * directory. Only files under that directory are readable; unknown paths
 * return 404 and the API is served by dedicated controllers.
 */
@RestController
public class ConsoleStaticController {

    private static final Map<String, MediaType> TYPES = Map.of(
        "html", MediaType.TEXT_HTML,
        "js", MediaType.parseMediaType("text/javascript"),
        "mjs", MediaType.parseMediaType("text/javascript"),
        "css", MediaType.parseMediaType("text/css"),
        "json", MediaType.APPLICATION_JSON,
        "svg", MediaType.parseMediaType("image/svg+xml"),
        "png", MediaType.IMAGE_PNG,
        "ico", MediaType.parseMediaType("image/x-icon"),
        "map", MediaType.APPLICATION_JSON
    );

    private final ConsoleProperties properties;

    public ConsoleStaticController(ConsoleProperties properties) {
        this.properties = properties;
    }

    @GetMapping({"/console", "/console/"})
    public ResponseEntity<byte[]> index() throws IOException {
        requireEnabled();
        return file(Path.of("index.html"), true);
    }

    @GetMapping("/console/assets/{*path}")
    public ResponseEntity<byte[]> asset(
        @PathVariable("path") String path
    ) throws IOException {
        requireEnabled();
        return file(Path.of("assets", stripLeadingSlash(path)), false);
    }

    @GetMapping("/console/{file:.+}")
    public ResponseEntity<byte[]> topLevel(
        @PathVariable("file") String file
    ) throws IOException {
        requireEnabled();
        return file(Path.of(file), false);
    }

    private ResponseEntity<byte[]> file(Path relative, boolean html) throws IOException {
        Path base = Path.of(properties.getStaticDir()).toAbsolutePath().normalize();
        Path target = base.resolve(relative).normalize();
        if (!target.startsWith(base) || !Files.isRegularFile(target)) {
            return ResponseEntity.notFound().build();
        }
        byte[] content = Files.readAllBytes(target);
        String name = target.getFileName().toString();
        int dot = name.lastIndexOf('.');
        String extension = dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
        MediaType type = TYPES.getOrDefault(extension, MediaType.APPLICATION_OCTET_STREAM);
        ResponseEntity.BodyBuilder builder = ResponseEntity.ok()
            .contentType(type)
            .cacheControl(html ? CacheControl.noStore() : CacheControl.noCache());
        if (html) {
            builder.header("Content-Security-Policy",
                "default-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; "
                    + "connect-src 'self'; base-uri 'none'; frame-ancestors 'none'");
        }
        return builder.body(content);
    }

    private void requireEnabled() {
        if (!properties.isEnabled()) {
            throw com.agentx.platform.core.error.PlatformException.notFound("Console is disabled");
        }
    }

    private static String stripLeadingSlash(String value) {
        String result = value == null ? "" : value;
        while (result.startsWith("/") || result.startsWith("\\")) {
            result = result.substring(1);
        }
        return result;
    }
}
