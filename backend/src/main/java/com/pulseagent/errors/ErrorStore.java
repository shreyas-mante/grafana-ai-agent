package com.pulseagent.errors;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.pulseagent.config.JsonUtil;
import com.pulseagent.security.Hashing;
import com.pulseagent.security.Redactor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/** Error groups per workspace, stored in the database. Messages are redacted before storage. */
@Service
public class ErrorStore {

    private static final int MAX_GROUPS_PER_WORKSPACE = 1000;
    private final JdbcTemplate db;

    public ErrorStore(JdbcTemplate db) {
        this.db = db;
    }

    public ErrorGroup record(String ws, ErrorEventRequest e, List<String> appPackages) {
        List<ErrorEventRequest.Frame> top = appFrames(e.frames(), appPackages, 1);
        ErrorEventRequest.Frame f = !top.isEmpty() ? top.get(0) : e.frames().isEmpty() ? null : e.frames().get(0);
        String where = f == null ? "" : (f.className().isEmpty() ? f.fileName() : f.className()) + "." + f.methodName() + ":" + f.lineNumber();
        String fingerprint = e.service() + "|" + e.exceptionClass() + "|" + where;
        String id = "err_" + Hashing.sha256Hex(fingerprint).substring(0, 16);

        ObjectNode data = JsonUtil.obj();
        data.put("environment", e.environment()).put("exceptionClass", e.exceptionClass())
                .put("message", JsonUtil.truncate(Redactor.redact(e.message()), 2000))
                .put("httpMethod", e.httpMethod()).put("path", Redactor.redact(e.path()));
        data.put("language", e.language());
        data.set("frames", JsonUtil.M.valueToTree(e.frames()));
        data.set("causes", JsonUtil.M.valueToTree(e.causes() == null ? List.of() : e.causes().stream()
                .map(c -> new ErrorEventRequest.Cause(c.exceptionClass(), Redactor.redact(c.message()))).toList()));
        Timestamp now = Timestamp.from(Instant.now());

        Optional<ErrorGroup> existing = get(ws, id);
        String sha = e.commitSha() == null || e.commitSha().isBlank() ? existing.map(ErrorGroup::commitSha).orElse(null) : e.commitSha();
        data.put("commitSha", sha);
        if (existing.isPresent()) {
            db.update("update error_groups set occurrences = occurrences + 1, last_seen = ?, data = ? where workspace_id = ? and id = ?",
                    now, JsonUtil.write(data), ws, id);
        } else {
            Integer n = db.queryForObject("select count(*) from error_groups where workspace_id = ?", Integer.class, ws);
            if (n != null && n >= MAX_GROUPS_PER_WORKSPACE) {
                db.update("delete from error_groups where workspace_id = ? and id = (select id from error_groups where workspace_id = ? order by last_seen limit 1)", ws, ws);
            }
            try {
                db.update("insert into error_groups(workspace_id, id, service, occurrences, first_seen, last_seen, data) values (?,?,?,?,?,?,?)",
                        ws, id, e.service(), 1, now, now, JsonUtil.write(data));
            } catch (DuplicateKeyException race) {
                db.update("update error_groups set occurrences = occurrences + 1, last_seen = ? where workspace_id = ? and id = ?", now, ws, id);
            }
        }
        return get(ws, id).orElseThrow();
    }

    public Optional<ErrorGroup> get(String ws, String id) {
        List<ErrorGroup> r = db.query("select id, service, occurrences, first_seen, last_seen, data from error_groups where workspace_id = ? and id = ?", this::map, ws, id);
        return r.isEmpty() ? Optional.empty() : Optional.of(r.get(0));
    }

    public List<ErrorGroup> recent(String ws, String service, int limit) {
        if (service == null || service.isBlank()) {
            return db.query("select id, service, occurrences, first_seen, last_seen, data from error_groups where workspace_id = ? order by last_seen desc limit ?", this::map, ws, limit);
        }
        return db.query("select id, service, occurrences, first_seen, last_seen, data from error_groups where workspace_id = ? and lower(service) = lower(?) order by last_seen desc limit ?",
                this::map, ws, service, limit);
    }

    /** Third-party and runtime locations in other ecosystems: never the customer's own code. */
    private static final Pattern LIBRARY_PATH = Pattern.compile(
            "(^|/)(node_modules|site-packages|dist-packages|vendor|\\.venv|venv|\\.cargo|\\.pnpm|gems|bower_components|__pycache__)(/|$)"
                    + "|^node:|^<|^/usr/(local/)?lib/|/go/pkg/mod/|/usr/local/go/src/|^runtime/|/rustc/|/\\.rustup/");

    static boolean isLibraryFrame(ErrorEventRequest.Frame f) {
        String p = f.fileName().replace('\\', '/');
        return !p.isEmpty() && LIBRARY_PATH.matcher(p).find();
    }

    /**
     * Prefixes only filter frames of their own kind, so one workspace can run services in several
     * languages: "com.acme" (no slash) filters JVM frames, "src/" (with a slash) filters frames that
     * carry a file path. A kind with no prefixes accepts every frame of that kind.
     */
    static boolean inPackages(ErrorEventRequest.Frame f, List<String> packages) {
        String file = f.fileName().replace('\\', '/');
        boolean jvm = !f.className().isEmpty() && !file.contains("/");
        List<String> mine = packages.stream().map(String::trim).filter(p -> !p.isEmpty() && p.contains("/") != jvm).toList();
        if (mine.isEmpty()) return true;
        String path = "/" + file.replaceFirst("^/+", "");
        for (String p : mine) {
            if (jvm ? f.className().startsWith(p) : path.contains("/" + p.replaceFirst("^/+", ""))) return true;
        }
        return false;
    }

    /**
     * Up to n frames from the customer's own code, from distinct classes (or files), innermost first.
     * JVM: by package prefix. Other languages: dependency folders such as node_modules and
     * site-packages are skipped, and a prefix like "src/" can narrow it further.
     */
    public static List<ErrorEventRequest.Frame> appFrames(List<ErrorEventRequest.Frame> frames, List<String> packages, int n) {
        if (frames == null) return List.of();
        Set<String> seen = new HashSet<>();
        List<ErrorEventRequest.Frame> out = new ArrayList<>();
        for (ErrorEventRequest.Frame f : frames) {
            if (f.lineNumber() <= 0) continue;
            if (isLibraryFrame(f)) continue;
            if (!inPackages(f, packages)) continue;
            String key = f.className().isEmpty() ? f.fileName() : f.className().replaceAll("\\$.*", "");
            if (!seen.add(key)) continue;
            out.add(f);
            if (out.size() >= n) break;
        }
        return out;
    }

    private ErrorGroup map(ResultSet rs, int i) throws SQLException {
        JsonNode d;
        try {
            d = JsonUtil.M.readTree(rs.getString(6));
        } catch (Exception e) {
            d = JsonUtil.obj();
        }
        List<ErrorEventRequest.Frame> frames = new ArrayList<>();
        for (JsonNode f : d.path("frames")) {
            frames.add(new ErrorEventRequest.Frame(f.path("className").asText(), f.path("methodName").asText(), f.path("fileName").asText(), f.path("lineNumber").asInt()));
        }
        List<ErrorEventRequest.Cause> causes = new ArrayList<>();
        for (JsonNode c : d.path("causes")) causes.add(new ErrorEventRequest.Cause(c.path("exceptionClass").asText(), c.path("message").asText()));
        return new ErrorGroup(rs.getString(1), rs.getString(2), d.path("environment").asText(null), d.path("exceptionClass").asText(),
                d.path("message").asText(null), d.path("httpMethod").asText(null), d.path("path").asText(null),
                d.path("commitSha").asText(null), rs.getLong(3), rs.getTimestamp(4).toInstant(), rs.getTimestamp(5).toInstant(), frames, causes,
                d.path("language").asText(null));
    }
}
