package com.pulseagent.api;

import com.pulseagent.deploy.DeployService;
import com.pulseagent.tenant.Actor;
import com.pulseagent.tenant.AuditService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;

/** Deploy Guard: CI tells Linecause about a deploy (ingest key), the app lists them with their verdicts. */
@RestController
@RequestMapping({"/api/deploys", "/api/v1/deploys"})
public class DeployController {

    public record DeployRequest(
            @NotBlank @Size(max = 100) @Pattern(regexp = "[A-Za-z0-9._-]+") String service,
            @Size(max = 40) @Pattern(regexp = "([0-9a-fA-F]{7,40})?") String commitSha,
            @Size(max = 100) @Pattern(regexp = "[A-Za-z0-9._+/-]*") String version,
            @Size(max = 50) @Pattern(regexp = "[A-Za-z0-9._-]*") String environment,
            @Size(max = 40) String deployedAt) {}

    private final DeployService deploys;
    private final AuditService audit;

    public DeployController(DeployService deploys, AuditService audit) {
        this.deploys = deploys;
        this.audit = audit;
    }

    @PostMapping
    public ResponseEntity<?> create(@Valid @RequestBody DeployRequest req) {
        Actor a = Actor.current();
        Instant at = null;
        if (req.deployedAt() != null && !req.deployedAt().isBlank()) {
            try {
                at = Instant.parse(req.deployedAt());
            } catch (DateTimeParseException e) {
                throw new IllegalArgumentException("deployedAt must be an ISO time like 2026-12-01T10:00:00Z");
            }
            Instant now = Instant.now();
            if (at.isAfter(now.plus(Duration.ofMinutes(5))) || at.isBefore(now.minus(Duration.ofHours(6)))) {
                throw new IllegalArgumentException("deployedAt must be within the last 6 hours");
            }
        }
        String sha = req.commitSha() == null || req.commitSha().isBlank() ? null : req.commitSha().toLowerCase();
        String version = req.version() == null || req.version().isBlank() ? null : req.version();
        String env = req.environment() == null || req.environment().isBlank() ? null : req.environment();
        Map<String, Object> d = deploys.record(a.workspaceId(), req.service(), sha, version, env, at);
        audit.log(a, "deploy.reported", req.service() + (sha == null ? "" : " " + sha.substring(0, Math.min(7, sha.length()))));
        return ResponseEntity.accepted().body(d);
    }

    @GetMapping
    public List<Map<String, Object>> list() {
        return deploys.list(Actor.current().workspaceId(), 50);
    }
}
