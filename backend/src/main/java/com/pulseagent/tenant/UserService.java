package com.pulseagent.tenant;

import com.pulseagent.config.AppProperties;
import com.pulseagent.security.Hashing;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/** People: sign-up, password login (bcrypt), workspace membership and invite links. */
@Service
public class UserService {

    public record User(String id, String email) {}

    public record Membership(String workspaceId, String role) {}

    private static final BCryptPasswordEncoder BCRYPT = new BCryptPasswordEncoder(12);
    // Compared against when the email doesn't exist, so timing doesn't reveal which emails are registered.
    /** At most two bcrypt hashes at once: each is deliberately CPU-heavy, and a burst must not starve other requests. */
    private static final java.util.concurrent.Semaphore HASH_SLOTS = new java.util.concurrent.Semaphore(2, true);

    private static <T> T hashing(java.util.function.Supplier<T> work) {
        HASH_SLOTS.acquireUninterruptibly();
        try {
            return work.get();
        } finally {
            HASH_SLOTS.release();
        }
    }

    private static final String DUMMY_HASH = BCRYPT.encode("not-a-real-password-" + Crypto.randomToken(8));

    private final JdbcTemplate db;
    private final WorkspaceService workspaces;
    private final AuditService audit;
    private final AppProperties props;

    private final com.pulseagent.billing.UsageService usage;

    public UserService(JdbcTemplate db, WorkspaceService workspaces, AuditService audit, AppProperties props, com.pulseagent.billing.UsageService usage) {
        this.usage = usage;
        this.db = db;
        this.workspaces = workspaces;
        this.audit = audit;
        this.props = props;
    }

    public static String normalizeEmail(String email) {
        String e = email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
        if (e.length() > 254 || !e.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")) throw new IllegalArgumentException("Enter a valid email address");
        return e;
    }

    public static void checkPassword(String p) {
        if (p == null || p.length() < 12) throw new IllegalArgumentException("Use at least 12 characters for your password");
        if (p.length() > 128) throw new IllegalArgumentException("Password is too long");
    }

    /** Creates an account. With an invite token it joins that workspace; otherwise it creates one. */
    @Transactional
    public Membership signup(String email, String password, String workspaceName, String inviteToken) {
        String e = normalizeEmail(email);
        checkPassword(password);
        return create(e, hashing(() -> BCRYPT.encode(password)), true, null, workspaceName, inviteToken);
    }

    /** Shared by password and Google sign-up: enforces the sign-up mode and invites, then creates user + membership. */
    private Membership create(String e, String passwordHash, boolean hasPassword, String googleSub, String workspaceName, String inviteToken) {
        String mode = props.platform().signup();
        Map<String, Object> invite = null;
        if (inviteToken != null && !inviteToken.isBlank()) {
            List<Map<String, Object>> rows = db.queryForList("select workspace_id, role from invites where token_hash = ? and used = false and expires_at > ?",
                    Hashing.sha256Hex(inviteToken), Timestamp.from(Instant.now()));
            if (rows.isEmpty()) throw new IllegalArgumentException("This invite link is invalid or has expired");
            invite = rows.get(0);
            checkMemberLimit((String) invite.get("workspace_id"));
        } else if (!"open".equals(mode)) {
            throw new IllegalArgumentException("Sign-up needs an invite link");
        }
        Integer exists = db.queryForObject("select count(*) from users where email = ?", Integer.class, e);
        if (exists != null && exists > 0) throw new IllegalArgumentException("Couldn't create the account. If you already have one, sign in instead.");

        String userId = "usr_" + Crypto.randomToken(9).replaceAll("[^A-Za-z0-9]", "x");
        db.update("insert into users(id, email, password_hash, has_password, google_sub, created_at) values (?,?,?,?,?,?)",
                userId, e, passwordHash, hasPassword, googleSub, Timestamp.from(Instant.now()));
        String ws;
        String role;
        if (invite != null) {
            ws = (String) invite.get("workspace_id");
            role = (String) invite.get("role");
            db.update("update invites set used = true where token_hash = ?", Hashing.sha256Hex(inviteToken));
        } else {
            String name = workspaceName == null || workspaceName.isBlank() ? "My workspace" : workspaceName.trim();
            if (name.length() > 100 || name.matches(".*[\\p{Cntrl}<>].*")) throw new IllegalArgumentException("Choose a shorter workspace name");
            ws = workspaces.create(name, e);
            role = "OWNER";
        }
        db.update("insert into memberships(user_id, workspace_id, role, created_at) values (?,?,?,?)", userId, ws, role, Timestamp.from(Instant.now()));
        audit.log(ws, e, "member.joined", role);
        return new Membership(ws, role);
    }

    public Optional<User> authenticate(String email, String password) {
        String e;
        try {
            e = normalizeEmail(email);
        } catch (IllegalArgumentException ex) {
            hashing(() -> BCRYPT.matches("x", DUMMY_HASH));
            return Optional.empty();
        }
        List<Map<String, Object>> rows = db.queryForList("select id, password_hash from users where email = ?", e);
        if (rows.isEmpty()) {
            hashing(() -> BCRYPT.matches(password == null ? "" : password, DUMMY_HASH));
            return Optional.empty();
        }
        boolean ok = password != null && password.length() <= 128 && hashing(() -> BCRYPT.matches(password, (String) rows.get(0).get("password_hash")));
        return ok ? Optional.of(new User((String) rows.get(0).get("id"), e)) : Optional.empty();
    }

    /**
     * Signs in with a verified Google identity. Finds the user by Google id, else links an existing account with
     * the same verified email, else creates one (subject to the sign-up mode and invites). Returns the user id.
     */
    @Transactional
    public String loginWithGoogle(String googleSub, String email, String workspaceName, String inviteToken) {
        if (googleSub == null || !googleSub.matches("[0-9A-Za-z_-]{1,64}")) throw new IllegalArgumentException("invalid");
        String e = normalizeEmail(email);
        List<String> bySub = db.queryForList("select id from users where google_sub = ?", String.class, googleSub);
        if (!bySub.isEmpty()) return bySub.get(0);
        List<Map<String, Object>> byEmail = db.queryForList("select id, google_sub from users where email = ?", e);
        if (!byEmail.isEmpty()) {
            String id = (String) byEmail.get(0).get("id");
            Object existing = byEmail.get(0).get("google_sub");
            if (existing != null && !googleSub.equals(existing)) throw new IllegalArgumentException("conflict");
            db.update("update users set google_sub = ? where id = ?", googleSub, id);
            firstWorkspace(id).ifPresent(ws -> audit.log(ws, e, "login.google.linked", "Google sign-in linked to this account"));
            return id;
        }
        // New account: no usable password until the user sets one on the Account page.
        String unusable = hashing(() -> BCRYPT.encode(Crypto.randomToken(32)));
        create(e, unusable, false, googleSub, workspaceName, inviteToken);
        return db.queryForObject("select id from users where email = ?", String.class, e);
    }

    private void checkMemberLimit(String ws) {
        var plan = usage.plan(ws);
        if (usage.members(ws) >= plan.members) {
            throw new IllegalArgumentException("This workspace's " + plan.label + " plan allows " + plan.members
                    + (plan.members == 1 ? " member" : " members") + ". Upgrade on the Plan page to add more.");
        }
    }

    public boolean hasPassword(String userId) {
        List<Boolean> r = db.queryForList("select has_password from users where id = ?", Boolean.class, userId);
        return r.isEmpty() || Boolean.TRUE.equals(r.get(0));
    }

    /**
     * Changes a user's password after checking the current one. Sessions issued before the change stop
     * working (see {@link #sessionRole}). Throws IllegalArgumentException with a user-facing message.
     */
    public void changePassword(String userId, String currentPassword, String newPassword) {
        List<Map<String, Object>> rows = db.queryForList("select password_hash, has_password from users where id = ?", userId);
        if (rows.isEmpty()) throw new IllegalArgumentException("Your account was not found.");
        String hash = (String) rows.get(0).get("password_hash");
        boolean firstPassword = Boolean.FALSE.equals(rows.get(0).get("has_password")); // Google-only account setting its first password
        boolean ok = firstPassword || (currentPassword != null && currentPassword.length() <= 128 && hashing(() -> BCRYPT.matches(currentPassword, hash)));
        if (!ok) throw new IllegalArgumentException("Your current password is incorrect.");
        checkPassword(newPassword);
        if (newPassword.equals(currentPassword)) throw new IllegalArgumentException("Choose a password different from your current one.");
        String newHash = hashing(() -> BCRYPT.encode(newPassword));
        // Whole seconds: a session issued in the same second as the change (this browser's new one) stays valid.
        Timestamp changedAt = Timestamp.from(Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS));
        db.update("update users set password_hash = ?, password_changed_at = ?, has_password = ? where id = ?", newHash, changedAt, true, userId);
    }

    /** The user's role in a workspace, unless the session was issued before the user's last password change. */
    public Optional<String> sessionRole(String userId, String workspaceId, long sessionIssuedAtEpochSecond) {
        List<Map<String, Object>> r = db.queryForList(
                "select m.role, u.password_changed_at from memberships m join users u on u.id = m.user_id where m.user_id = ? and m.workspace_id = ?",
                userId, workspaceId);
        if (r.isEmpty()) return Optional.empty();
        Object changed = r.get(0).get("password_changed_at");
        if (changed instanceof Timestamp t && sessionIssuedAtEpochSecond < t.toInstant().getEpochSecond()) return Optional.empty();
        return Optional.of((String) r.get(0).get("role"));
    }

    public Optional<String> email(String userId) {
        List<String> r = db.queryForList("select email from users where id = ?", String.class, userId);
        return r.isEmpty() ? Optional.empty() : Optional.of(r.get(0));
    }

    public Optional<String> role(String userId, String workspaceId) {
        List<String> r = db.queryForList("select role from memberships where user_id = ? and workspace_id = ?", String.class, userId, workspaceId);
        return r.isEmpty() ? Optional.empty() : Optional.of(r.get(0));
    }

    public Optional<String> firstWorkspace(String userId) {
        List<String> r = db.queryForList("select workspace_id from memberships where user_id = ? order by created_at limit 1", String.class, userId);
        return r.isEmpty() ? Optional.empty() : Optional.of(r.get(0));
    }

    public String createInvite(Actor by, String role) {
        if (!"OWNER".equals(role) && !"MEMBER".equals(role)) throw new IllegalArgumentException("Role must be OWNER or MEMBER");
        checkMemberLimit(by.workspaceId());
        String token = Crypto.randomToken(24);
        db.update("insert into invites(token_hash, workspace_id, role, created_by, expires_at) values (?,?,?,?,?)",
                Hashing.sha256Hex(token), by.workspaceId(), role, by.display(), Timestamp.from(Instant.now().plus(Duration.ofDays(7))));
        audit.log(by, "invite.created", role);
        return token;
    }

    public List<Map<String, Object>> members(String ws) {
        return db.queryForList("select u.id, u.email, m.role, m.created_at from memberships m join users u on u.id = m.user_id where m.workspace_id = ? order by m.created_at", ws);
    }

    @Transactional
    public void removeMember(Actor by, String userId) {
        Integer owners = db.queryForObject("select count(*) from memberships where workspace_id = ? and role = 'OWNER' and user_id <> ?", Integer.class, by.workspaceId(), userId);
        if (owners == null || owners == 0) throw new IllegalArgumentException("A workspace needs at least one other owner first");
        if (db.update("delete from memberships where workspace_id = ? and user_id = ?", by.workspaceId(), userId) > 0) {
            audit.log(by, "member.removed", userId);
        }
    }

    @Transactional
    public void joinWithInvite(String userId, String inviteToken) {
        List<Map<String, Object>> rows = db.queryForList("select workspace_id, role from invites where token_hash = ? and used = false and expires_at > ?",
                Hashing.sha256Hex(inviteToken), Timestamp.from(Instant.now()));
        if (rows.isEmpty()) throw new IllegalArgumentException("This invite link is invalid or has expired");
        String ws = (String) rows.get(0).get("workspace_id");
        if (role(userId, ws).isPresent()) throw new IllegalArgumentException("You're already a member of that workspace");
        checkMemberLimit(ws);
        db.update("insert into memberships(user_id, workspace_id, role, created_at) values (?,?,?,?)", userId, ws, rows.get(0).get("role"), Timestamp.from(Instant.now()));
        db.update("update invites set used = true where token_hash = ?", Hashing.sha256Hex(inviteToken));
        audit.log(ws, email(userId).orElse(userId), "member.joined", String.valueOf(rows.get(0).get("role")));
    }
}
