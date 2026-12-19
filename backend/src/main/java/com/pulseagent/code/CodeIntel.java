package com.pulseagent.code;

import com.pulseagent.code.CodeModels.BlameInfo;
import com.pulseagent.code.CodeModels.CodeContext;
import com.pulseagent.code.CodeModels.CodeProvider;
import com.pulseagent.code.CodeModels.CommitInfo;
import com.pulseagent.errors.ErrorEventRequest;
import com.pulseagent.security.Redactor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Maps a stack frame to the exact file and line at the deployed commit, with blame details. */
public class CodeIntel {

    private static final Logger log = LoggerFactory.getLogger(CodeIntel.class);
    private static final int CONTEXT_LINES = 12;
    private final CodeProvider provider;

    public CodeIntel(CodeProvider provider) {
        this.provider = provider;
    }

    /** GitHub (workspace token) or a local checkout (operator-configured, bootstrap workspace only). */
    public static CodeIntel github(String repo, String token) {
        return new CodeIntel(new GitHubProvider(repo, token, "https://api.github.com"));
    }

    public static CodeIntel local(String path) {
        return new CodeIntel(new LocalGitProvider(path));
    }

    public String providerName() { return provider == null ? "none" : provider.name(); }

    public Optional<CodeContext> context(ErrorEventRequest.Frame frame, String commitSha) {
        if (provider == null || frame == null || frame.lineNumber() <= 0) return Optional.empty();
        String ref = commitSha != null && commitSha.matches("[0-9a-f]{7,40}") ? commitSha : "HEAD";
        try {
            Optional<Resolved> path = resolvePath(frame, ref);
            if (path.isEmpty() && !"HEAD".equals(ref)) {
                ref = "HEAD";
                path = resolvePath(frame, ref);
            }
            if (path.isEmpty()) return Optional.empty();
            String note = path.get().approximate()
                    ? "Mapped from compiled output to the source file; the line may be approximate. Run Node with --enable-source-maps for exact lines." : null;
            String content = provider.fileContent(ref, path.get().path());
            if (content == null && !"HEAD".equals(ref)) {
                note = "Commit " + ref + " was not found; showing the latest code instead.";
                ref = "HEAD";
                content = provider.fileContent(ref, path.get().path());
            }
            if (content == null) return Optional.empty();
            List<String> all = content.lines().toList();
            int line = Math.min(frame.lineNumber(), Math.max(1, all.size()));
            int start = Math.max(1, line - CONTEXT_LINES);
            int end = Math.min(all.size(), line + CONTEXT_LINES);
            List<String> snippet = all.subList(start - 1, end).stream()
                    .map(l -> Redactor.redact(l.length() > 300 ? l.substring(0, 300) : l)).toList();
            Map<Integer, BlameInfo> blames = provider.blameRange(ref, path.get().path(), start, end);
            BlameInfo blame = blames.get(line);
            List<String> lineCommits = new ArrayList<>();
            for (int n = start; n <= end; n++) {
                BlameInfo b = blames.get(n);
                lineCommits.add(b == null ? null : b.shortCommit());
            }
            Map<String, BlameInfo> distinct = new LinkedHashMap<>();
            blames.values().forEach(b -> distinct.putIfAbsent(b.commit(), b));
            List<BlameInfo> recent = distinct.values().stream()
                    .sorted(Comparator.comparing((BlameInfo b) -> b.date() == null ? "" : b.date()).reversed())
                    .limit(5).toList();
            return Optional.of(new CodeContext(provider.name(), path.get().path(), line, ref, start, snippet, blame,
                    lineCommits, recent, note));
        } catch (Exception e) {
            log.warn("Code lookup failed: {}", e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    public List<CommitInfo> recentCommits(int hours) {
        if (provider == null) return List.of();
        try {
            return provider.recentCommits(hours);
        } catch (Exception e) {
            return List.of();
        }
    }

    /** A repository file matching a frame; approximate when it was mapped from compiled output (dist/foo.js to src/foo.ts). */
    public record Resolved(String path, boolean approximate) {}

    private Optional<Resolved> resolvePath(ErrorEventRequest.Frame frame, String ref) {
        return resolve(frame, provider.listFiles(ref));
    }

    /**
     * Matches a stack frame against the files that exist in the repository.
     * JVM frames use the package path of the class plus the file name. Frames from any other language
     * carry a file path (absolute, relative or inside a container such as /app/...): the longest
     * trailing part of it that exists in the repository wins, which makes /srv/app/services/pay.py
     * find services/pay.py wherever the code was deployed.
     */
    public static Optional<Resolved> resolve(ErrorEventRequest.Frame frame, List<String> files) {
        String file = frame.fileName().replace('\\', '/');
        if (file.contains("/")) return resolveByPath(file, files);
        String cls = frame.className();
        int dollar = cls.indexOf('$');
        if (dollar > 0) cls = cls.substring(0, dollar);
        int lastDot = cls.lastIndexOf('.');
        String pkgPath = lastDot > 0 ? cls.substring(0, lastDot).replace('.', '/') : "";
        String fileName = !file.isBlank() ? file : cls.isEmpty() ? "" : cls.substring(lastDot + 1) + ".java";
        if (fileName.isEmpty()) return Optional.empty();
        String suffix = (pkgPath.isEmpty() ? "" : pkgPath + "/") + fileName;
        List<String> hits = files.stream().filter(f -> f.equals(suffix) || f.endsWith("/" + suffix)).toList();
        // With a package path the match is specific; a bare file name is only trusted when it is unique.
        if (!hits.isEmpty() && (!pkgPath.isEmpty() || hits.size() == 1)) {
            return Optional.of(new Resolved(hits.stream().min(Comparator.comparingInt(String::length)).get(), false));
        }
        if (!hits.isEmpty()) return Optional.empty();
        List<String> byName = files.stream().filter(f -> f.equals(fileName) || f.endsWith("/" + fileName)).toList();
        return byName.size() == 1 ? Optional.of(new Resolved(byName.get(0), false)) : Optional.empty();
    }

    private static Optional<Resolved> resolveByPath(String raw, List<String> files) {
        String p = raw.replaceFirst("^(webpack-internal:///|webpack://[^/]*/|file:///?)", "/")
                .replaceAll("[?#].*$", "").replaceFirst("^\\./+", "").replaceFirst("^/+", "");
        String[] seg = p.split("/");
        for (int k = seg.length; k >= 1; k--) {
            String suffix = String.join("/", Arrays.copyOfRange(seg, seg.length - k, seg.length));
            for (String cand : variants(suffix)) {
                boolean swapped = !cand.equals(suffix);
                List<String> hits = files.stream().filter(f -> f.equals(cand) || f.endsWith("/" + cand)).toList();
                // A bare file name is only trusted when it is unique in the repository.
                if (k >= 2 && !hits.isEmpty()) return Optional.of(new Resolved(hits.stream().min(Comparator.comparingInt(String::length)).get(), swapped));
                if (k == 1 && hits.size() == 1) return Optional.of(new Resolved(hits.get(0), swapped));
            }
        }
        return Optional.empty();
    }

    /** The path itself, then TypeScript sources for compiled JavaScript, with and without the build folder. */
    private static List<String> variants(String suffix) {
        List<String> v = new ArrayList<>();
        v.add(suffix);
        String stripped = suffix.replaceFirst("^(dist|build|out|lib|compiled|\\.next/server)/", "");
        for (String base : stripped.equals(suffix) ? List.of(suffix) : List.of(suffix, stripped)) {
            if (!base.equals(suffix) && !v.contains(base)) v.add(base);
            String noExt = base.replaceFirst("\\.(m|c)?jsx?$", "");
            if (!noExt.equals(base)) for (String ext : List.of(".ts", ".tsx", ".mts", ".jsx")) v.add(noExt + ext);
        }
        return v;
    }
}
