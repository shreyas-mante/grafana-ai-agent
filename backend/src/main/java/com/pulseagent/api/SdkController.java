package com.pulseagent.api;

import org.springframework.core.io.ClassPathResource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Set;

/**
 * The one-file SDKs, served as plain text so people can read the code in a browser before running it
 * (and curl -O works). Only these exact names are served; nothing else can be requested through here.
 */
@RestController
public class SdkController {

    private static final Set<String> FILES = Set.of("linecause.py", "linecause.js", "linecause.d.ts");

    @GetMapping("/sdk/{name:linecause\\.(?:py|js|d\\.ts)}")
    public ResponseEntity<String> file(@PathVariable String name) throws IOException {
        if (!FILES.contains(name)) return ResponseEntity.notFound().build();
        var res = new ClassPathResource("static/sdk/" + name);
        if (!res.exists()) return ResponseEntity.notFound().build();
        String body = new String(res.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        return ResponseEntity.ok()
                .contentType(new MediaType("text", "plain", StandardCharsets.UTF_8))
                .cacheControl(CacheControl.maxAge(Duration.ofMinutes(5)).cachePublic())
                .header("Content-Disposition", "inline; filename=\"" + name + "\"")
                .header("X-Content-Type-Options", "nosniff")
                .body(body);
    }
}
