package com.pulseagent.billing;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

/** A workspace's plan and its usage this month (UTC calendar month). */
@Service
public class UsageService {

    public record Usage(String period, long aiTokens, int investigations) {}

    public record PlanState(Plan plan, Instant expiresAt) {}

    private final JdbcTemplate db;

    public UsageService(JdbcTemplate db) {
        this.db = db;
    }

    public static String currentPeriod() {
        return YearMonth.now(ZoneOffset.UTC).toString();
    }

    /** The plan in force: a paid plan past its expiry falls back to Free. */
    public PlanState planState(String ws) {
        List<Map<String, Object>> r = db.queryForList("select plan, plan_expires_at from workspaces where id = ?", ws);
        if (r.isEmpty()) return new PlanState(Plan.FREE, null);
        Plan p = Plan.of((String) r.get(0).get("plan")).orElse(Plan.FREE);
        Instant exp = r.get(0).get("plan_expires_at") instanceof Timestamp t ? t.toInstant() : null;
        if (p != Plan.FREE && exp != null && exp.isBefore(Instant.now())) return new PlanState(Plan.FREE, exp);
        return new PlanState(p, p == Plan.FREE ? null : exp);
    }

    public Plan plan(String ws) {
        return planState(ws).plan();
    }

    public Usage usage(String ws) {
        String period = currentPeriod();
        List<Map<String, Object>> r = db.queryForList("select ai_tokens, investigations from workspace_usage where workspace_id = ? and period = ?", ws, period);
        if (r.isEmpty()) return new Usage(period, 0, 0);
        return new Usage(period, ((Number) r.get(0).get("ai_tokens")).longValue(), ((Number) r.get(0).get("investigations")).intValue());
    }

    public boolean aiAllowed(String ws) {
        return usage(ws).aiTokens() < plan(ws).aiTokensPerMonth;
    }

    public boolean investigationAllowed(String ws) {
        return usage(ws).investigations() < plan(ws).investigationsPerMonth;
    }

    public void addAiTokens(String ws, long tokens) {
        if (tokens > 0) add(ws, "ai_tokens", tokens);
    }

    public void countInvestigation(String ws) {
        add(ws, "investigations", 1);
    }

    /** Portable upsert (Postgres and H2): update, else insert, retrying once if another thread inserted first. */
    private void add(String ws, String column, long amount) {
        String period = currentPeriod();
        String update = "update workspace_usage set " + column + " = " + column + " + ? where workspace_id = ? and period = ?";
        if (db.update(update, amount, ws, period) > 0) return;
        try {
            db.update("insert into workspace_usage(workspace_id, period, " + column + ") values (?,?,?)", ws, period, amount);
        } catch (DuplicateKeyException e) {
            db.update(update, amount, ws, period);
        }
    }

    /** Sets a workspace's plan; a paid plan runs for the given number of days from now (or from its current expiry). */
    public Instant setPlan(String ws, Plan plan, int days) {
        if (plan == Plan.FREE) {
            db.update("update workspaces set plan = ?, plan_expires_at = null where id = ?", plan.id(), ws);
            return null;
        }
        PlanState current = planState(ws);
        Instant from = current.plan() == plan && current.expiresAt() != null && current.expiresAt().isAfter(Instant.now())
                ? current.expiresAt() : Instant.now();
        Instant until = from.plusSeconds(days * 86_400L);
        db.update("update workspaces set plan = ?, plan_expires_at = ? where id = ?", plan.id(), Timestamp.from(until), ws);
        return until;
    }

    public int members(String ws) {
        Integer n = db.queryForObject("select count(*) from memberships where workspace_id = ?", Integer.class, ws);
        return n == null ? 0 : n;
    }
}
