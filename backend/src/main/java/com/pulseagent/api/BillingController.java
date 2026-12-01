package com.pulseagent.api;

import com.pulseagent.billing.BillingService;
import com.pulseagent.billing.Plan;
import com.pulseagent.billing.UsageService;
import com.pulseagent.llm.LlmFactory;
import com.pulseagent.tenant.Actor;
import com.pulseagent.tenant.UserService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Plans, usage and UPI upgrades for workspaces; plus the platform admin's approval endpoints. */
@RestController
public class BillingController {

    public record UpgradeRequest(@NotBlank @Size(max = 10) String plan, @NotBlank @Size(max = 40) String utr) {}

    public record Decision(@Size(max = 300) String note) {}

    public record SetPlan(@NotBlank @Size(max = 10) String plan, @Min(1) @Max(3660) int days) {}

    private final BillingService billing;
    private final UsageService usage;
    private final UserService users;
    private final LlmFactory llms;

    public BillingController(BillingService billing, UsageService usage, UserService users, LlmFactory llms) {
        this.billing = billing;
        this.usage = usage;
        this.users = users;
        this.llms = llms;
    }

    static Map<String, Object> planJson(Plan p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", p.id());
        m.put("name", p.label);
        m.put("priceInr", p.priceInr);
        m.put("aiTokens", p.aiTokensPerMonth);
        m.put("investigations", p.investigationsPerMonth);
        m.put("members", p.members);
        return m;
    }

    @GetMapping("/api/billing")
    public Map<String, Object> billing() {
        Actor a = Actor.current();
        String ws = a.workspaceId();
        var state = usage.planState(ws);
        var u = usage.usage(ws);
        Map<String, Object> m = new LinkedHashMap<>();
        Map<String, Object> plan = planJson(state.plan());
        plan.put("expiresAt", state.expiresAt() == null ? null : state.expiresAt().toString());
        m.put("plan", plan);
        m.put("period", u.period());
        m.put("usage", Map.of("aiTokens", u.aiTokens(), "investigations", u.investigations(), "members", usage.members(ws)));
        m.put("aiSource", llms.usesBuiltIn(ws) ? "builtin" : llms.forWorkspace(ws).isPresent() ? "own" : "none");
        List<Map<String, Object>> plans = new ArrayList<>();
        for (Plan p : Plan.values()) plans.add(planJson(p));
        m.put("plans", plans);
        m.put("upi", billing.upi().orElse(null));
        m.put("pending", billing.pending(ws).orElse(null));
        return m;
    }

    @PostMapping("/api/billing/upgrade")
    public ResponseEntity<?> upgrade(@Valid @RequestBody UpgradeRequest req) {
        Actor a = Actor.current();
        if (a.role() != Actor.Role.OWNER) return ResponseEntity.status(403).body(Map.of("error", "Only workspace owners can change the plan."));
        return ResponseEntity.accepted().body(billing.requestUpgrade(a, req.plan(), req.utr()));
    }

    // ---------- Platform admin (the operator of this PulseAgent server) ----------

    private String adminEmail() {
        Actor a = Actor.current();
        if (a.id().startsWith("key:") || !"session".equals(a.via())) return null;
        String email = users.email(a.id()).orElse(null);
        return billing.isAdmin(email) ? email : null;
    }

    @GetMapping("/api/platform/upgrades")
    public ResponseEntity<?> requests(@RequestParam(defaultValue = "PENDING") String status) {
        if (adminEmail() == null) return ResponseEntity.status(404).build();
        String s = status.matches("PENDING|APPROVED|REJECTED|ALL") ? status : "PENDING";
        return ResponseEntity.ok(billing.requests(s));
    }

    @PostMapping("/api/platform/upgrades/{id}/approve")
    public ResponseEntity<?> approve(@PathVariable String id, @Valid @RequestBody(required = false) Decision d) {
        String admin = adminEmail();
        if (admin == null) return ResponseEntity.status(404).build();
        return ResponseEntity.ok(billing.decide(id, true, admin, d == null ? null : d.note()));
    }

    @PostMapping("/api/platform/upgrades/{id}/reject")
    public ResponseEntity<?> reject(@PathVariable String id, @Valid @RequestBody(required = false) Decision d) {
        String admin = adminEmail();
        if (admin == null) return ResponseEntity.status(404).build();
        return ResponseEntity.ok(billing.decide(id, false, admin, d == null ? null : d.note()));
    }

    @GetMapping("/api/platform/workspaces")
    public ResponseEntity<?> workspaces() {
        if (adminEmail() == null) return ResponseEntity.status(404).build();
        return ResponseEntity.ok(billing.workspaces());
    }

    @PostMapping("/api/platform/workspaces/{id}/plan")
    public ResponseEntity<?> setPlan(@PathVariable String id, @Valid @RequestBody SetPlan req) {
        String admin = adminEmail();
        if (admin == null) return ResponseEntity.status(404).build();
        Plan plan = Plan.of(req.plan()).orElseThrow(() -> new IllegalArgumentException("Unknown plan"));
        var until = billing.setPlan(id, plan, req.days(), admin);
        return ResponseEntity.ok(Map.of("plan", plan.id(), "until", String.valueOf(until)));
    }
}
