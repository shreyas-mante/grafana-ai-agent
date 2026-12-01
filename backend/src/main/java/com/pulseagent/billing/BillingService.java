package com.pulseagent.billing;

import com.pulseagent.tenant.Actor;
import com.pulseagent.tenant.AuditService;
import com.pulseagent.tenant.Crypto;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Manual UPI billing: a workspace owner pays by UPI and submits the 12-digit UTR; a platform admin
 * checks it in their bank app and approves, which extends the plan by 30 days.
 */
@Service
public class BillingService {

    public static final int PERIOD_DAYS = 30;

    private final JdbcTemplate db;
    private final UsageService usage;
    private final AuditService audit;
    private final Set<String> admins;
    private final String upiId;
    private final String upiName;

    public BillingService(JdbcTemplate db, UsageService usage, AuditService audit,
                          @Value("${app.billing.admins:}") String admins,
                          @Value("${app.billing.upi-id:}") String upiId,
                          @Value("${app.billing.upi-name:PulseAgent}") String upiName) {
        this.db = db;
        this.usage = usage;
        this.audit = audit;
        this.admins = Arrays.stream(admins.split(",")).map(s -> s.trim().toLowerCase(Locale.ROOT)).filter(s -> !s.isEmpty()).collect(Collectors.toSet());
        this.upiId = upiId == null ? "" : upiId.trim();
        this.upiName = upiName == null || upiName.isBlank() ? "PulseAgent" : upiName.trim();
    }

    public boolean isAdmin(String email) {
        return email != null && admins.contains(email.trim().toLowerCase(Locale.ROOT));
    }

    public Optional<Map<String, String>> upi() {
        if (!upiId.matches("[A-Za-z0-9._-]{2,64}@[A-Za-z0-9.-]{2,64}")) return Optional.empty();
        return Optional.of(Map.of("id", upiId, "name", upiName));
    }

    public Optional<Map<String, Object>> pending(String ws) {
        List<Map<String, Object>> r = db.queryForList(
                "select id, plan, amount_inr, utr, created_at from upgrade_requests where workspace_id = ? and status = 'PENDING' order by created_at desc", ws);
        return r.isEmpty() ? Optional.empty() : Optional.of(r.get(0));
    }

    @Transactional
    public Map<String, Object> requestUpgrade(Actor by, String planId, String utr) {
        Plan plan = Plan.of(planId).filter(p -> p != Plan.FREE).orElseThrow(() -> new IllegalArgumentException("Choose the Pro or Team plan"));
        String u = utr == null ? "" : utr.replaceAll("\\s", "");
        if (!u.matches("[0-9]{12}")) throw new IllegalArgumentException("Enter the 12-digit UPI transaction ID (UTR / UPI Ref No.) from your payment app");
        if (upi().isEmpty()) throw new IllegalArgumentException("UPI payments are not set up yet. Email us to upgrade.");
        if (pending(by.workspaceId()).isPresent()) throw new IllegalArgumentException("You already have a payment waiting for confirmation");
        String id = "upg_" + Crypto.randomToken(9).replaceAll("[^A-Za-z0-9]", "x");
        try {
            db.update("insert into upgrade_requests(id, workspace_id, plan, amount_inr, utr, requested_by, status, created_at) values (?,?,?,?,?,?,?,?)",
                    id, by.workspaceId(), plan.id(), plan.priceInr, u, by.display(), "PENDING", Timestamp.from(Instant.now()));
        } catch (DuplicateKeyException e) {
            throw new IllegalArgumentException("That transaction ID was already submitted");
        }
        audit.log(by, "billing.upgrade_requested", plan.label + " · UTR ending " + u.substring(8));
        return Map.of("id", id, "status", "PENDING");
    }

    public List<Map<String, Object>> requests(String status) {
        return db.queryForList("""
                select r.id, r.workspace_id, w.name as workspace_name, r.plan, r.amount_inr, r.utr, r.requested_by, r.status, r.note,
                       r.created_at, r.decided_at, r.decided_by
                from upgrade_requests r join workspaces w on w.id = r.workspace_id
                where (? = 'ALL' or r.status = ?) order by r.created_at desc limit 200""", status, status);
    }

    @Transactional
    public Map<String, Object> decide(String requestId, boolean approve, String adminEmail, String note) {
        List<Map<String, Object>> r = db.queryForList("select workspace_id, plan, status from upgrade_requests where id = ?", requestId);
        if (r.isEmpty()) throw new IllegalArgumentException("Request not found");
        if (!"PENDING".equals(r.get(0).get("status"))) throw new IllegalArgumentException("This request was already decided");
        String ws = (String) r.get(0).get("workspace_id");
        Plan plan = Plan.of((String) r.get(0).get("plan")).orElseThrow();
        String cleanNote = note == null ? null : note.replaceAll("[\\p{Cntrl}<>]", "").substring(0, Math.min(note.length(), 300));
        db.update("update upgrade_requests set status = ?, note = ?, decided_at = ?, decided_by = ? where id = ?",
                approve ? "APPROVED" : "REJECTED", cleanNote, Timestamp.from(Instant.now()), adminEmail, requestId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("status", approve ? "APPROVED" : "REJECTED");
        if (approve) out.put("planUntil", String.valueOf(usage.setPlan(ws, plan, PERIOD_DAYS)));
        audit.log(ws, adminEmail, approve ? "billing.upgrade_approved" : "billing.upgrade_rejected", plan.label + (cleanNote == null ? "" : " · " + cleanNote));
        return out;
    }

    public List<Map<String, Object>> workspaces() {
        String period = UsageService.currentPeriod();
        return db.queryForList("""
                select w.id, w.name, w.plan, w.plan_expires_at, w.created_at,
                       (select count(*) from memberships m where m.workspace_id = w.id) as members,
                       (select min(u.email) from memberships m join users u on u.id = m.user_id where m.workspace_id = w.id and m.role = 'OWNER') as owner_email,
                       coalesce((select ai_tokens from workspace_usage x where x.workspace_id = w.id and x.period = ?), 0) as ai_tokens,
                       coalesce((select investigations from workspace_usage x where x.workspace_id = w.id and x.period = ?), 0) as investigations
                from workspaces w order by w.created_at desc limit 500""", period, period);
    }

    public Instant setPlan(String ws, Plan plan, int days, String adminEmail) {
        Integer exists = db.queryForObject("select count(*) from workspaces where id = ?", Integer.class, ws);
        if (exists == null || exists == 0) throw new IllegalArgumentException("Workspace not found");
        Instant until = usage.setPlan(ws, plan, days);
        audit.log(ws, adminEmail, "billing.plan_set", plan.label + (until == null ? "" : " until " + until));
        return until;
    }
}
