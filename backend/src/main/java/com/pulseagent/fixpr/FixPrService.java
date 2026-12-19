package com.pulseagent.fixpr;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.pulseagent.config.AppProperties;
import com.pulseagent.investigation.Investigation;
import com.pulseagent.investigation.InvestigationRepo;
import com.pulseagent.security.Redactor;
import com.pulseagent.tenant.Actor;
import com.pulseagent.tenant.AuditService;
import com.pulseagent.tenant.SettingsService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Turns the fix an investigation suggested into a GitHub pull request, only when a workspace owner asks.
 * It applies the diff to the default branch, commits it to a new branch and opens the pull request.
 * It never merges, never touches CI configuration or secrets files, never creates or deletes files,
 * and refuses a diff it cannot place with confidence. Review and merge stay with people.
 */
@Service
public class FixPrService {

    public record FileChange(String path, long additions, long deletions) {}

    public record Preview(boolean available, String reason, String title, String body, String branch, List<FileChange> files, String diff) {}

    @FunctionalInterface
    interface GitHubFactory { GitHubWrite create(String repo, String token); }

    static final int MAX_FILES = 5;
    static final int MAX_CHANGED_LINES = 400;
    static final int MAX_DIFF_CHARS = 100_000;
    private static final Pattern SAFE_PATH = Pattern.compile("[A-Za-z0-9_./@+ -]{1,300}");

    private final SettingsService settings;
    private final InvestigationRepo repo;
    private final AuditService audit;
    private final String publicUrl;
    private final GitHubFactory github;

    @Autowired
    public FixPrService(SettingsService settings, InvestigationRepo repo, AuditService audit, AppProperties props) {
        this(settings, repo, audit, props, (r, t) -> new GitHubRest(props.code().githubApiUrl(), r, t));
    }

    FixPrService(SettingsService settings, InvestigationRepo repo, AuditService audit, AppProperties props, GitHubFactory github) {
        this.settings = settings;
        this.repo = repo;
        this.audit = audit;
        this.publicUrl = props.platform().publicUrl() == null ? "" : props.platform().publicUrl().replaceAll("/+$", "");
        this.github = github;
    }

    /** True when the workspace has a repository and a write token. */
    public boolean configured(String ws) {
        return settings.has(ws, "github.repo") && settings.has(ws, "github.writeToken");
    }

    // ------------------------------------------------------------------ preview (no GitHub calls)

    public Preview preview(Investigation inv) {
        JsonNode r = inv.report();
        if (r == null) return no("The investigation has no report yet.");
        String diff = r.path("suggestedFix").path("diff").asText("");
        if (diff.isBlank()) return no("This investigation has no suggested code change to turn into a pull request.");
        if (diff.length() > MAX_DIFF_CHARS) return no("The suggested change is too large to turn into a pull request automatically.");
        List<DiffApplier.FileDiff> files;
        try {
            files = DiffApplier.parse(diff);
        } catch (DiffApplier.DiffException e) {
            return no(e.getMessage());
        }
        List<String> problems = new ArrayList<>();
        long changed = 0;
        for (DiffApplier.FileDiff f : files) {
            changed += f.additions() + f.deletions();
            if (f.created() || f.deleted()) { problems.add(f.path() + " would be created or deleted, which Linecause does not do automatically."); continue; }
            String blocked = blocked(f.path());
            if (blocked != null) problems.add(f.path() + " " + blocked + ".");
            else if (f.hunks().isEmpty()) problems.add(f.path() + " has no changes in the diff.");
        }
        if (files.size() > MAX_FILES) problems.add("The change touches " + files.size() + " files; Linecause only opens pull requests for up to " + MAX_FILES + ".");
        if (changed > MAX_CHANGED_LINES) problems.add("The change is " + changed + " lines; Linecause only opens pull requests for up to " + MAX_CHANGED_LINES + ".");
        if (!problems.isEmpty()) return no(String.join(" ", problems));
        String title = "Fix: " + trunc(r.path("title").asText(inv.question), 90);
        String branch = "linecause/fix-" + inv.id.substring(4, Math.min(inv.id.length(), 12));
        List<FileChange> changes = files.stream().map(f -> new FileChange(f.path(), f.additions(), f.deletions())).toList();
        return new Preview(true, null, title, body(inv, r), branch, changes, diff);
    }

    private static Preview no(String reason) {
        return new Preview(false, reason, null, null, null, List.of(), null);
    }

    /** Why a path must not be changed automatically, or null when it is fine. */
    static String blocked(String path) {
        if (!SAFE_PATH.matcher(path).matches()) return "has characters Linecause does not use in a path";
        if (path.startsWith("/") || path.contains("..") || path.contains("//")) return "is not a path inside the repository";
        String lower = path.toLowerCase(Locale.ROOT);
        if (lower.startsWith(".git/") || lower.contains("/.git/")) return "is inside the .git folder";
        if (lower.startsWith(".github/") || lower.contains("/.github/")) return "is CI or GitHub configuration, which can run code with your secrets, so Linecause never changes it";
        String name = lower.substring(lower.lastIndexOf('/') + 1);
        if (name.startsWith(".env") || name.endsWith(".pem") || name.endsWith(".key") || name.equals("id_rsa") || name.equals("credentials.json")) return "looks like a secrets file";
        return null;
    }

    private String body(Investigation inv, JsonNode r) {
        StringBuilder b = new StringBuilder();
        b.append("## What happened\n").append(r.path("summary").asText(r.path("title").asText())).append("\n\n");
        b.append("## Root cause\n").append(r.path("likelyCause").asText("Not determined."))
                .append(" (").append(r.path("confidence").asText("unknown")).append(" confidence)\n");
        if (r.path("codeFinding").hasNonNull("file")) {
            b.append("\nCode: `").append(r.path("codeFinding").path("file").asText()).append(":").append(r.path("codeFinding").path("line").asInt()).append("`\n");
        }
        b.append("\n## The fix\n").append(r.path("suggestedFix").path("explanation").asText("See the diff.")).append("\n");
        if (r.path("evidence").isArray() && !r.path("evidence").isEmpty()) {
            b.append("\n## Evidence\n");
            for (JsonNode e : r.path("evidence")) {
                b.append("- ").append(e.path("signal").asText()).append(": ").append(e.path("before").asText()).append(" -> ").append(e.path("after").asText()).append("\n");
            }
        }
        String repro = inv.writeup("repro:en");
        if (repro != null && !repro.isBlank()) {
            b.append("\n<details><summary>A test that reproduces the bug (fails before this change, passes after)</summary>\n\n```\n")
                    .append(trunc(repro.replace("```", "'''"), 6000)).append("\n```\n</details>\n");
        }
        b.append("\n---\nOpened by Linecause after a workspace owner clicked \"Open fix pull request\". Linecause never merges. ")
                .append("This change was written by an AI from the evidence of one incident: **review it and run your tests before merging.**\n\n")
                .append("Investigation: ").append(publicUrl).append("/#/app/inv/").append(inv.id).append("\n");
        return Redactor.redact(b.toString());
    }

    // ------------------------------------------------------------------ open the pull request

    public Map<String, Object> open(Actor actor, Investigation inv) {
        if (!actor.isOwner()) throw new IllegalArgumentException("Only workspace owners can open pull requests.");
        ObjectNode existing = inv.fixPr();
        if (existing != null) return result(existing.path("url").asText(), existing.path("number").asInt(), existing.path("branch").asText(), true);
        Preview p = preview(inv);
        if (!p.available()) throw new IllegalArgumentException(p.reason());
        String ws = inv.workspaceId;
        String repoName = settings.get(ws, "github.repo");
        String token = settings.get(ws, "github.writeToken");
        if (repoName == null || token == null) throw new IllegalArgumentException("Add a GitHub repository and write token under Connect, in Fix pull requests, first.");

        GitHubWrite gh = github.create(repoName, token);
        var info = gh.repo();
        if (!info.canPush()) throw new IllegalArgumentException("The token cannot push to " + repoName + ". It needs Contents and Pull requests write access.");
        String base = info.defaultBranch();
        String baseSha = gh.branchSha(base);

        Map<String, String> newContent = new LinkedHashMap<>();
        Map<String, String> blobSha = new LinkedHashMap<>();
        for (DiffApplier.FileDiff f : DiffApplier.parse(p.diff())) {
            var current = gh.file(f.path(), base);
            if (current == null) throw new IllegalArgumentException(f.path() + " was not found on " + base + ". The code may have moved since the investigation.");
            try {
                newContent.put(f.path(), DiffApplier.apply(current.content(), f));
            } catch (DiffApplier.DiffException e) {
                throw new IllegalArgumentException("Could not apply the fix: " + e.getMessage() + " Apply the diff by hand instead.");
            }
            blobSha.put(f.path(), current.sha());
        }

        String branch = p.branch();
        if (!gh.createBranch(branch, baseSha)) {
            branch = branch + "-" + Long.toString(System.currentTimeMillis() / 1000, 36);
            if (!gh.createBranch(branch, baseSha)) throw new IllegalArgumentException("Could not create a branch for the fix.");
        }
        try {
            String message = trunc(p.title(), 70) + "\n\nOpened by Linecause from investigation " + inv.id + ".";
            for (var e : newContent.entrySet()) gh.putFile(e.getKey(), branch, message, e.getValue(), blobSha.get(e.getKey()));
            var pull = gh.createPull(p.title(), p.body(), branch, base);
            inv.setFixPr(pull.url(), pull.number(), branch, actor.display());
            repo.save(inv);
            audit.log(actor, "fixpr.opened", repoName + " #" + pull.number() + " from " + inv.id);
            return result(pull.url(), pull.number(), branch, false);
        } catch (RuntimeException e) {
            gh.deleteBranch(branch);   // do not leave a half-made branch behind
            throw e;
        }
    }

    private static Map<String, Object> result(String url, int number, String branch, boolean alreadyOpen) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("url", url);
        m.put("number", number);
        m.put("branch", branch);
        m.put("alreadyOpen", alreadyOpen);
        return m;
    }

    private static String trunc(String s, int max) {
        if (s == null) return "";
        String one = s.replaceAll("\\s+", " ").trim();
        return one.length() <= max ? one : one.substring(0, max - 1) + "…";
    }
}
