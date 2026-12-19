package com.pulseagent.deploy;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.pulseagent.config.JsonUtil;
import com.pulseagent.errors.ErrorStore;
import com.pulseagent.investigation.InvestigationService;
import com.pulseagent.notify.NotificationService;
import com.pulseagent.tenant.AuditService;
import com.pulseagent.tenant.Crypto;
import com.pulseagent.tenant.EnvFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Deploy Guard. CI reports each deploy; for the next 15 minutes Linecause checks (at +4, +9 and +15 minutes)
 * whether errors or latency got worse than before it. A bad deploy starts an investigation and alerts Slack;
 * a good one is marked healthy. Idle servers stay quiet: the poller sleeps until the next check is due.
 */
@Service
public class DeployService {

    private static final Logger log = LoggerFactory.getLogger(DeployService.class);
    static final int[] CHECK_MINUTES = {4, 9, 15};
    private static final int MAX_WATCHING = 20;
    private static final long MAX_SLEEP_SECONDS = 6 * 3600;

    private final JdbcTemplate db;
    private final EnvFactory envs;
    private final ErrorStore errors;
    private final InvestigationService investigations;
    private final NotificationService notify;
    private final AuditService audit;
    private volatile Instant nextDue;

    public DeployService(JdbcTemplate db, EnvFactory envs, ErrorStore errors, InvestigationService investigations,
                         NotificationService notify, AuditService audit) {
        this.db = db;
        this.envs = envs;
        this.errors = errors;
        this.investigations = investigations;
        this.notify = notify;
        this.audit = audit;
    }

    // ------------------------------------------------------------------ recording and listing

    /** Records a deploy and starts watching it. The same service and commit reported twice within 10 minutes is one deploy. */
    public Map<String, Object> record(String ws, String service, String sha, String version, String environment, Instant deployedAt) {
        Instant now = Instant.now();
        Instant at = deployedAt == null ? now : deployedAt;
        List<String> same = db.queryForList("select id from deploys where workspace_id = ? and service = ? and coalesce(commit_sha, '') = ? and deployed_at > ?",
                String.class, ws, service, sha == null ? "" : sha, Timestamp.from(at.minus(Duration.ofMinutes(10))));
        if (!same.isEmpty()) return get(ws, same.get(0));
        Integer watching = db.queryForObject("select count(*) from deploys where workspace_id = ? and status = 'WATCHING'", Integer.class, ws);
        if (watching != null && watching >= MAX_WATCHING) throw new IllegalStateException("Too many deploys are being watched right now. Try again in a few minutes.");
        String id = "dpl_" + Crypto.randomToken(9).replaceAll("[^A-Za-z0-9]", "x");
        Instant first = at.plus(Duration.ofMinutes(CHECK_MINUTES[0]));
        if (first.isBefore(now.plusSeconds(5))) first = now.plusSeconds(5);
        db.update("insert into deploys(id, workspace_id, service, commit_sha, version, environment, deployed_at, status, check_at, checks, created_at) values (?,?,?,?,?,?,?,?,?,?,?)",
                id, ws, service, sha, version, environment, Timestamp.from(at), "WATCHING", Timestamp.from(first), 0, Timestamp.from(now));
        nextDue = null;
        return get(ws, id);
    }

    public Map<String, Object> get(String ws, String id) {
        return db.query("select id, service, commit_sha, version, environment, deployed_at, status, checks, verdict, investigation_id, check_at from deploys where workspace_id = ? and id = ?",
                (rs, n) -> row(rs), ws, id).stream().findFirst().orElse(null);
    }

    public List<Map<String, Object>> list(String ws, int limit) {
        return db.query("select id, service, commit_sha, version, environment, deployed_at, status, checks, verdict, investigation_id, check_at from deploys where workspace_id = ? order by deployed_at desc limit ?",
                (rs, n) -> row(rs), ws, limit);
    }

    private static Map<String, Object> row(java.sql.ResultSet rs) throws java.sql.SQLException {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", rs.getString(1));
        m.put("service", rs.getString(2));
        m.put("commitSha", rs.getString(3));
        m.put("version", rs.getString(4));
        m.put("environment", rs.getString(5));
        m.put("deployedAt", rs.getTimestamp(6).toInstant().toString());
        m.put("status", rs.getString(7));
        m.put("checks", rs.getInt(8));
        String v = rs.getString(9);
        if (v != null) {
            try {
                m.put("verdict", JsonUtil.M.readTree(v));
            } catch (Exception ignored) {
                // unreadable verdict: leave it out
            }
        }
        m.put("investigationId", rs.getString(10));
        Timestamp next = rs.getTimestamp(11);
        m.put("nextCheckAt", next == null ? null : next.toInstant().toString());
        return m;
    }

    // ------------------------------------------------------------------ the checker

    @Scheduled(fixedDelay = 30_000, initialDelay = 25_000)
    void tick() {
        Instant due = nextDue;
        if (due != null && Instant.now().isBefore(due)) return;
        runDue();
        Timestamp next = db.queryForObject("select min(check_at) from deploys where status = 'WATCHING'", Timestamp.class);
        Instant cap = Instant.now().plusSeconds(MAX_SLEEP_SECONDS);
        nextDue = next == null || next.toInstant().isAfter(cap) ? cap : next.toInstant();
    }

    void runDue() {
        Timestamp now = Timestamp.from(Instant.now());
        List<Map<String, Object>> due = db.queryForList("select id, workspace_id, service, commit_sha, deployed_at, checks from deploys where status = 'WATCHING' and check_at <= ? order by check_at limit 20", now);
        for (Map<String, Object> d : due) {
            String id = (String) d.get("id");
            // Claim by pushing the next check forward first, so two servers never judge the same deploy.
            int claimed = db.update("update deploys set check_at = ? where id = ? and status = 'WATCHING' and check_at <= ?",
                    Timestamp.from(Instant.now().plusSeconds(120)), id, now);
            if (claimed == 0) continue;
            try {
                check((String) d.get("workspace_id"), id, (String) d.get("service"), (String) d.get("commit_sha"),
                        ((Timestamp) d.get("deployed_at")).toInstant(), ((Number) d.get("checks")).intValue());
            } catch (Exception e) {
                log.warn("Deploy check {} failed: {}", id, e.getMessage());
            }
        }
    }

    private void check(String ws, String id, String service, String sha, Instant deployedAt, int checksDone) {
        Instant now = Instant.now();
        var env = envs.forWorkspace(ws);
        DeployGuard.Verdict v = DeployGuard.evaluate(env.prometheus(), service, deployedAt, now, errors.recent(ws, service, 20));
        int done = checksDone + 1;
        boolean last = done >= CHECK_MINUTES.length;
        String json = verdictJson(v, now, done);
        switch (v.status()) {
            case WORSE -> {
                db.update("update deploys set status = 'WORSE', check_at = null, checks = ?, verdict = ? where id = ?", done, json, id);
                onWorse(ws, id, service, sha, v);
            }
            case OK, UNKNOWN -> {
                if (last) {
                    db.update("update deploys set status = ?, check_at = null, checks = ?, verdict = ? where id = ?",
                            v.status() == DeployGuard.Status.OK ? "HEALTHY" : "UNKNOWN", done, json, id);
                } else {
                    Instant next = deployedAt.plus(Duration.ofMinutes(CHECK_MINUTES[done]));
                    if (next.isBefore(Instant.now().plusSeconds(20))) next = Instant.now().plusSeconds(20);
                    db.update("update deploys set check_at = ?, checks = ?, verdict = ? where id = ?", Timestamp.from(next), done, json, id);
                }
            }
        }
    }

    private void onWorse(String ws, String id, String service, String sha, DeployGuard.Verdict v) {
        String shortSha = sha == null ? "" : sha.substring(0, Math.min(7, sha.length()));
        audit.log(ws, "deploy-guard", "deploy.worse", service + (shortSha.isEmpty() ? "" : " " + shortSha) + ": " + String.join("; ", v.reasons()));
        String invId = null;
        try {
            String q = "The deploy" + (shortSha.isEmpty() ? "" : " of " + shortSha) + " to " + service + " looks worse than before: "
                    + String.join("; ", v.reasons()) + ". Find the root cause and say whether to roll back.";
            invId = investigations.start(ws, q.length() > 900 ? q.substring(0, 900) : q, service, 60, v.topNewErrorId(), "deploy").id;
            db.update("update deploys set investigation_id = ? where id = ?", invId, id);
        } catch (Exception e) {
            log.warn("Could not start the investigation for deploy {}: {}", id, e.getMessage());
        }
        try {
            notify.deployWorse(ws, service, shortSha, v.reasons(), invId);
        } catch (Exception e) {
            log.warn("Deploy alert failed for {}: {}", id, e.getClass().getSimpleName());
        }
    }

    static String verdictJson(DeployGuard.Verdict v, Instant at, int checks) {
        ObjectNode o = JsonUtil.obj();
        o.put("status", v.status().name()).put("checkedAt", at.toString()).put("checks", checks);
        ArrayNode sigs = o.putArray("signals");
        v.signals().forEach(s -> sigs.addObject().put("name", s.name()).put("before", s.before()).put("after", s.after()).put("bad", s.bad()));
        ArrayNode reasons = o.putArray("reasons");
        v.reasons().forEach(reasons::add);
        if (v.note() != null) o.put("note", v.note());
        return JsonUtil.write(o);
    }

}
