package com.pulseagent.demo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.pulseagent.billing.Plan;
import com.pulseagent.billing.UsageService;
import com.pulseagent.config.JsonUtil;
import com.pulseagent.errors.ErrorEventRequest;
import com.pulseagent.errors.ErrorStore;
import com.pulseagent.tenant.SettingsService;
import com.pulseagent.tenant.WorkspaceService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Random;

/**
 * The public, read-only demo workspace behind "Try the live demo". It is rebuilt from bundled sample
 * data at every startup, with timestamps and charts moved to "now", so visitors always see a fresh
 * incident. Demo sessions can only read (AuthFilter blocks every write), so nothing here runs tools,
 * calls an AI provider or reaches outside the server.
 */
@Service
public class DemoService {

    public static final String WORKSPACE = "ws_demo";
    private static final Logger log = LoggerFactory.getLogger(DemoService.class);

    private final JdbcTemplate db;
    private final WorkspaceService workspaces;
    private final ErrorStore errors;
    private final UsageService usage;
    private final SettingsService settings;
    private final boolean enabled;

    public DemoService(JdbcTemplate db, WorkspaceService workspaces, ErrorStore errors, UsageService usage, SettingsService settings,
                       @Value("${app.demo.enabled:true}") boolean enabled) {
        this.db = db;
        this.workspaces = workspaces;
        this.errors = errors;
        this.usage = usage;
        this.settings = settings;
        this.enabled = enabled;
    }

    public boolean enabled() { return enabled; }

    @EventListener(ApplicationReadyEvent.class)
    @Order(5)
    public void seed() {
        if (!enabled) return;
        try {
            rebuild(Instant.now());
            log.info("Demo workspace ready");
        } catch (Exception e) {
            log.warn("Could not build the demo workspace: {}", e.getMessage());
        }
    }

    void rebuild(Instant now) throws Exception {
        for (String t : List.of("audit_events", "workspace_usage", "upgrade_requests")) {
            db.update("delete from " + t + " where workspace_id = ?", WORKSPACE);
        }
        db.update("delete from workspaces where id = ?", WORKSPACE); // cascades to everything else
        workspaces.create(WORKSPACE, "Demo: Acme Payments", "demo");
        usage.setPlan(WORKSPACE, Plan.TEAM, 3650);
        settings.setRaw(WORKSPACE, "business.avgOrderValueInr", "180");   // makes the incident cost show in rupees

        Instant incident = now.minus(Duration.ofMinutes(38));
        Instant started = now.minus(Duration.ofMinutes(18));
        Instant finished = started.plusSeconds(41);

        // The error group the SDK would have reported.
        var group = errors.record(WORKSPACE, new ErrorEventRequest("payment-service", "production", "489bb416076edae4c3ff3bfe3cadb76bbf5fc2dc",
                "com.demo.payment.ConnectionPool$PoolExhaustedException",
                "HikariPool-1 - Connection is not available, request timed out after 500ms (active=10, max=10)",
                "POST", "/api/payments",
                List.of(new ErrorEventRequest.Frame("com.demo.payment.ConnectionPool", "acquire", "ConnectionPool.java", 26),
                        new ErrorEventRequest.Frame("com.demo.payment.PaymentService", "charge", "PaymentService.java", 18),
                        new ErrorEventRequest.Frame("com.demo.payment.PaymentController", "pay", "PaymentController.java", 31)),
                List.of()), List.of("com.demo"));
        db.update("update error_groups set occurrences = ?, first_seen = ?, last_seen = ? where workspace_id = ? and id = ?",
                3455, Timestamp.from(incident), Timestamp.from(now.minusSeconds(40)), WORKSPACE, group.id());

        // The AI investigation, with charts rebuilt around the incident.
        ObjectNode inv;
        try (InputStream in = new ClassPathResource("demo/investigation.json").getInputStream()) {
            inv = (ObjectNode) JsonUtil.M.readTree(in);
        }
        String oldErr = "err_120d5ef43c77ed9e";
        String text = JsonUtil.write(inv).replace(oldErr, group.id());
        inv = (ObjectNode) JsonUtil.M.readTree(text);
        inv.put("createdAt", started.toString()).put("finishedAt", finished.toString())
                .put("durationSeconds", 41.0).put("errorGroupId", group.id()).put("status", "COMPLETED");
        for (JsonNode m : inv.path("chat")) ((ObjectNode) m).put("at", finished.plusSeconds(90).toString());
        // The saved write-ups: real timestamps instead of placeholders.
        if (inv.path("writeups") instanceof ObjectNode wr) {
            wr.fields().forEachRemaining(e -> {
                ObjectNode w = (ObjectNode) e.getValue();
                w.put("text", w.path("text").asText().replace("{{started}}", started.toString()).replace("{{finished}}", finished.toString()));
                w.put("at", finished.plusSeconds(120).toString());
            });
        }
        rebuildCharts((ArrayNode) inv.path("charts"), incident, now);
        db.update("insert into investigations(id, workspace_id, status, trigger_type, question, service, lookback_minutes, error_group_id, title, confidence, created_at, finished_at, data) values (?,?,?,?,?,?,?,?,?,?,?,?,?)",
                inv.path("id").asText(), WORKSPACE, "COMPLETED", inv.path("trigger").asText(), inv.path("question").asText(),
                inv.path("service").asText(), inv.path("lookbackMinutes").asInt(30), group.id(), inv.path("title").asText(),
                "high", Timestamp.from(started), Timestamp.from(finished), JsonUtil.write(inv));

        // The rollback the agent proposed, waiting for an owner.
        ObjectNode payload = JsonUtil.obj().put("kind", "rollback").put("target", "payment-service@5aef153")
                .put("details", "Revert 5aef153 (run gateway authorization inside the pooled unit of work) and redeploy payment-service.");
        db.update("insert into actions(id, workspace_id, investigation_id, type, title, payload, reason, status, proposed_at) values (?,?,?,?,?,?,?,?,?)",
                "act_demo_rollback", WORKSPACE, inv.path("id").asText(), "webhook", "Roll back commit 5aef153 in payment-service",
                JsonUtil.write(payload), "5xx rate rose from 0.4% to 72.9% and the DB pool is at 100% since 5aef153 was deployed; traffic is flat.",
                "PENDING", Timestamp.from(finished));

        // A paused health check, so the Schedules page has something to show (paused: demo never runs tools).
        db.update("insert into schedules(id, workspace_id, name, question, service, interval_minutes, enabled, last_run_at, next_run_at, created_at) values (?,?,?,?,?,?,?,?,?,?)",
                "sch_demo_checkout", WORKSPACE, "Checkout health check", "Is checkout healthy? Compare errors and latency with the last hour.",
                "payment-service", 15, false, Timestamp.from(now.minus(Duration.ofHours(1))), Timestamp.from(now.plus(Duration.ofDays(3650))),
                Timestamp.from(now.minus(Duration.ofDays(6))));

        // Deploy Guard history: the bad deploy behind the incident, and an earlier healthy one.
        Instant badDeploy = incident.minus(Duration.ofMinutes(1));
        String badVerdict = "{\"status\":\"WORSE\",\"checkedAt\":\"" + badDeploy.plus(Duration.ofMinutes(4)) + "\",\"checks\":1,\"signals\":["
                + "{\"name\":\"5xx error rate (%)\",\"before\":0.4,\"after\":72.9,\"bad\":true},"
                + "{\"name\":\"Latency (s)\",\"before\":0.042,\"after\":1.756,\"bad\":true}],"
                + "\"reasons\":[\"5xx error rate (%) went from 0.400 to 72.9\",\"Latency (s) went from 0.0420 to 1.76\"]}";
        db.update("insert into deploys(id, workspace_id, service, commit_sha, version, environment, deployed_at, status, check_at, checks, verdict, investigation_id, created_at) values (?,?,?,?,?,?,?,?,?,?,?,?,?)",
                "dpl_demobad0001", WORKSPACE, "payment-service", "5aef153", "v2.8.0", "production", Timestamp.from(badDeploy), "WORSE", null, 1, badVerdict, inv.path("id").asText(), Timestamp.from(badDeploy));
        Instant goodDeploy = now.minus(Duration.ofDays(3));
        String goodVerdict = "{\"status\":\"OK\",\"checkedAt\":\"" + goodDeploy.plus(Duration.ofMinutes(15)) + "\",\"checks\":3,\"signals\":["
                + "{\"name\":\"5xx error rate (%)\",\"before\":0.4,\"after\":0.5,\"bad\":false},"
                + "{\"name\":\"Latency (s)\",\"before\":0.041,\"after\":0.043,\"bad\":false}],\"reasons\":[]}";
        db.update("insert into deploys(id, workspace_id, service, commit_sha, version, environment, deployed_at, status, check_at, checks, verdict, created_at) values (?,?,?,?,?,?,?,?,?,?,?,?)",
                "dpl_demogood001", WORKSPACE, "payment-service", "489bb41", "v2.7.3", "production", Timestamp.from(goodDeploy), "HEALTHY", null, 3, goodVerdict, Timestamp.from(goodDeploy));

        db.update("insert into audit_events(workspace_id, actor, action, detail, event_at) values (?,?,?,?,?)",
                WORKSPACE, "sdk", "error.reported", "PoolExhaustedException in payment-service", Timestamp.from(incident));
        db.update("insert into audit_events(workspace_id, actor, action, detail, event_at) values (?,?,?,?,?)",
                WORKSPACE, "agent", "investigation.completed", "Connection pool exhausted by slow gateway calls (high confidence)", Timestamp.from(finished));
        db.update("insert into audit_events(workspace_id, actor, action, detail, event_at) values (?,?,?,?,?)",
                WORKSPACE, "agent", "action.proposed", "webhook: Roll back commit 5aef153 in payment-service", Timestamp.from(finished));
    }

    /** Healthy baseline, then the incident: values per chart (baseline, incident) chosen to match the report. */
    private static void rebuildCharts(ArrayNode charts, Instant incident, Instant now) {
        Random r = new Random(42);
        long end = now.getEpochSecond();
        long start = end - 45 * 60;
        for (JsonNode c : charts) {
            String title = c.path("title").asText();
            double base, bad, noise;
            if (title.startsWith("5xx")) { base = 0.4; bad = 72.9; noise = 0.15; }
            else if (title.startsWith("p95")) { base = 0.042; bad = 1.756; noise = 0.04; }
            else if (title.startsWith("Connection pool")) { base = 35; bad = 100; noise = 0.06; }
            else { base = 19.4; bad = 20.2; noise = 0.03; }
            ArrayNode pts = JsonUtil.arr();
            double sumB = 0, sumA = 0, min = Double.MAX_VALUE, max = 0, last = 0;
            int nB = 0, nA = 0;
            for (long t = start; t <= end; t += 15) {
                double target = t < incident.getEpochSecond() ? base : bad;
                double v = Math.max(0, target * (1 + (r.nextDouble() - 0.5) * 2 * noise));
                if (title.startsWith("Connection pool")) v = Math.min(100, v);
                v = Math.round(v * 10000) / 10000.0;
                pts.add(JsonUtil.arr().add(t).add(v));
                if (t < incident.getEpochSecond()) { sumB += v; nB++; } else { sumA += v; nA++; }
                min = Math.min(min, v); max = Math.max(max, v); last = v;
            }
            ObjectNode o = (ObjectNode) c;
            o.set("points", pts);
            double bm = sumB / Math.max(1, nB), am = sumA / Math.max(1, nA);
            ObjectNode s = JsonUtil.obj();
            s.put("points", pts.size()).put("min", min).put("max", max).put("mean", (sumB + sumA) / pts.size()).put("last", last)
                    .put("baselineMean", Math.round(bm * 10000) / 10000.0).put("recentMean", Math.round(am * 10000) / 10000.0)
                    .put("changePercent", Math.round((am - bm) / Math.max(1e-9, bm) * 10000) / 100.0);
            o.set("summary", s);
        }
    }
}
