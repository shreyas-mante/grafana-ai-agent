package com.pulseagent.api;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.pulseagent.investigation.Investigation;
import com.pulseagent.investigation.InvestigationService;
import com.pulseagent.fixpr.FixPrService;
import com.pulseagent.investigation.WriteupService;
import com.pulseagent.tenant.Actor;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** Investigations API, used by the web UI (/api) and by integrations with an API key (/api/v1). */
@RestController
@RequestMapping({"/api/investigations", "/api/v1/investigations"})
public class InvestigationController {

    public record CreateRequest(
            @NotBlank @Size(max = 1000) String question,
            @Size(max = 100) @Pattern(regexp = "[A-Za-z0-9._-]*") String service,
            @Min(5) @Max(1440) Integer lookbackMinutes,
            @Pattern(regexp = "(err_[0-9a-f]{16})?") String errorGroupId) {}

    public record ChatRequest(@NotBlank @Size(max = 2000) String message) {}

    public record WriteupRequest(@NotBlank @Pattern(regexp = "engineer|manager|ceo|customer|postmortem|repro") String kind,
                                 @Pattern(regexp = "(en|hi|hinglish)?") String lang) {}

    static final String ID = "inv_[0-9a-f]{16}";
    private final InvestigationService service;
    private final WriteupService writeups;
    private final FixPrService fixPr;

    public InvestigationController(InvestigationService service, WriteupService writeups, FixPrService fixPr) {
        this.service = service;
        this.writeups = writeups;
        this.fixPr = fixPr;
    }

    @PostMapping
    public ResponseEntity<ObjectNode> create(@Valid @RequestBody CreateRequest req) {
        Actor a = Actor.current();
        String svc = req.service() == null || req.service().isBlank() ? null : req.service();
        String err = req.errorGroupId() == null || req.errorGroupId().isBlank() ? null : req.errorGroupId();
        Investigation inv = service.start(a.workspaceId(), req.question(), svc, req.lookbackMinutes(), err, err != null ? "error" : "user");
        ObjectNode body = inv.toJson(false);
        body.put("statusUrl", "/api/v1/investigations/" + inv.id);
        return ResponseEntity.accepted().body(body);
    }

    @GetMapping
    public List<Map<String, Object>> list() {
        return service.list(Actor.current().workspaceId());
    }

    @GetMapping("/{id}")
    public ResponseEntity<ObjectNode> get(@PathVariable String id) {
        if (!id.matches(ID)) return ResponseEntity.notFound().build();
        return service.get(Actor.current().workspaceId(), id).map(i -> ResponseEntity.ok(i.toJson(true))).orElse(ResponseEntity.notFound().build());
    }

    @PostMapping("/{id}/chat")
    public ResponseEntity<?> chat(@PathVariable String id, @Valid @RequestBody ChatRequest req) {
        if (!id.matches(ID)) return ResponseEntity.notFound().build();
        var inv = service.get(Actor.current().workspaceId(), id);
        if (inv.isEmpty()) return ResponseEntity.notFound().build();
        if (inv.get().status() != Investigation.Status.COMPLETED) {
            return ResponseEntity.status(409).body(Map.of("error", "Wait for the investigation to finish first."));
        }
        return ResponseEntity.ok(Map.of("answer", service.chat(inv.get(), req.message())));
    }

    /** What the incident cost: failed requests and, with an average order value set, the rupees at risk. */
    @GetMapping("/{id}/impact")
    public ResponseEntity<?> impact(@PathVariable String id) {
        if (!id.matches(ID)) return ResponseEntity.notFound().build();
        return service.get(Actor.current().workspaceId(), id).<ResponseEntity<?>>map(i -> ResponseEntity.ok(writeups.impact(i)))
                .orElse(ResponseEntity.notFound().build());
    }

    /** Writes (or rewrites) an audience summary, postmortem or reproduction test and stores it with the investigation. */
    @PostMapping("/{id}/writeups")
    public ResponseEntity<?> writeup(@PathVariable String id, @Valid @RequestBody WriteupRequest req) {
        if (!id.matches(ID)) return ResponseEntity.notFound().build();
        var inv = service.get(Actor.current().workspaceId(), id);
        if (inv.isEmpty()) return ResponseEntity.notFound().build();
        if (inv.get().status() != Investigation.Status.COMPLETED) {
            return ResponseEntity.status(409).body(Map.of("error", "Wait for the investigation to finish first."));
        }
        var r = writeups.generate(inv.get(), req.kind(), req.lang());
        return ResponseEntity.ok(Map.of("kind", r.kind(), "lang", r.lang(), "text", r.text(), "source", r.source(), "note", r.note() == null ? "" : r.note()));
    }

    /** What a fix pull request would contain, and whether this workspace can open one. Contacts nothing. */
    @GetMapping("/{id}/fix-pr")
    public ResponseEntity<?> fixPrPreview(@PathVariable String id) {
        if (!id.matches(ID)) return ResponseEntity.notFound().build();
        Actor a = Actor.current();
        var inv = service.get(a.workspaceId(), id);
        if (inv.isEmpty()) return ResponseEntity.notFound().build();
        var p = fixPr.preview(inv.get());
        Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("available", p.available());
        m.put("reason", p.reason());
        m.put("title", p.title());
        m.put("body", p.body());
        m.put("branch", p.branch());
        m.put("files", p.files());
        m.put("diff", p.diff());
        m.put("configured", fixPr.configured(a.workspaceId()));
        m.put("fixPr", inv.get().fixPr());
        return ResponseEntity.ok(m);
    }

    /** Opens the pull request (owners only). Never merges. */
    @PostMapping("/{id}/fix-pr")
    public ResponseEntity<?> openFixPr(@PathVariable String id) {
        if (!id.matches(ID)) return ResponseEntity.notFound().build();
        var inv = service.get(Actor.current().workspaceId(), id);
        if (inv.isEmpty()) return ResponseEntity.notFound().build();
        if (inv.get().status() != Investigation.Status.COMPLETED) {
            return ResponseEntity.status(409).body(Map.of("error", "Wait for the investigation to finish first."));
        }
        return ResponseEntity.status(201).body(fixPr.open(Actor.current(), inv.get()));
    }
}
