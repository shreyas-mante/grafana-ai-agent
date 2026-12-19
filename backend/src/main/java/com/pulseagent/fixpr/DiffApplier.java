package com.pulseagent.fixpr;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Applies a unified diff written by a person or an AI. AI diffs often have wrong line numbers or counts in the
 * hunk headers, so hunks are located by their content (the old lines), nearest to where the header says. Anything
 * unclear (no match, two equally good matches, creating or deleting files) is refused instead of guessed.
 * Line endings and trailing whitespace of the original file are preserved.
 */
public final class DiffApplier {
    private DiffApplier() {}

    public enum Kind { CONTEXT, ADD, DEL }

    public record Line(Kind kind, String text) {}

    public record Hunk(int oldStart, List<Line> lines) {
        List<String> oldBlock() { return lines.stream().filter(l -> l.kind() != Kind.ADD).map(Line::text).toList(); }
        long additions() { return lines.stream().filter(l -> l.kind() == Kind.ADD).count(); }
        long deletions() { return lines.stream().filter(l -> l.kind() == Kind.DEL).count(); }
    }

    public record FileDiff(String path, boolean created, boolean deleted, List<Hunk> hunks) {
        public long additions() { return hunks.stream().mapToLong(Hunk::additions).sum(); }
        public long deletions() { return hunks.stream().mapToLong(Hunk::deletions).sum(); }
    }

    public static class DiffException extends RuntimeException {
        public DiffException(String message) { super(message); }
    }

    private static final Pattern HUNK = Pattern.compile("^@@ -(\\d+)(?:,\\d+)? \\+\\d+(?:,\\d+)? @@.*$");

    // ------------------------------------------------------------------ parsing

    public static List<FileDiff> parse(String diff) {
        if (diff == null || diff.isBlank()) throw new DiffException("There is no diff to apply.");
        String[] lines = diff.replace("\r\n", "\n").split("\n", -1);
        List<FileDiff> files = new ArrayList<>();
        int i = 0;
        while (i < lines.length) {
            String l = lines[i];
            if (l.startsWith("--- ") && i + 1 < lines.length && lines[i + 1].startsWith("+++ ")) {
                String oldPath = headerPath(l.substring(4));
                String newPath = headerPath(lines[i + 1].substring(4));
                i += 2;
                List<Hunk> hunks = new ArrayList<>();
                while (i < lines.length) {
                    Matcher m = HUNK.matcher(lines[i]);
                    if (!m.matches()) {
                        if (lines[i].startsWith("--- ") && i + 1 < lines.length && lines[i + 1].startsWith("+++ ")) break;
                        if (lines[i].startsWith("diff --git ")) break;
                        i++;
                        continue;
                    }
                    int oldStart = Integer.parseInt(m.group(1));
                    i++;
                    List<Line> body = new ArrayList<>();
                    while (i < lines.length && !lines[i].startsWith("@@") && !lines[i].startsWith("diff --git ")
                            && !(lines[i].startsWith("--- ") && i + 1 < lines.length && lines[i + 1].startsWith("+++ "))) {
                        String b = lines[i];
                        if (b.startsWith("\\")) { i++; continue; }                         // "\ No newline at end of file"
                        if (b.startsWith("+")) body.add(new Line(Kind.ADD, b.substring(1)));
                        else if (b.startsWith("-")) body.add(new Line(Kind.DEL, b.substring(1)));
                        else if (b.startsWith(" ")) body.add(new Line(Kind.CONTEXT, b.substring(1)));
                        else if (b.isEmpty()) body.add(new Line(Kind.CONTEXT, ""));         // an AI stripped the single space
                        else break;
                        i++;
                    }
                    // Trailing blank context lines are usually just the end of the diff text.
                    while (!body.isEmpty() && body.get(body.size() - 1).kind() == Kind.CONTEXT && body.get(body.size() - 1).text().isEmpty()
                            && (i >= lines.length || lines[i].isEmpty() || lines[i].startsWith("diff ") || lines[i].startsWith("--- "))) {
                        body.remove(body.size() - 1);
                    }
                    if (!body.isEmpty()) hunks.add(new Hunk(oldStart, body));
                }
                boolean created = oldPath.equals("/dev/null");
                boolean deleted = newPath.equals("/dev/null");
                files.add(new FileDiff(created ? newPath : oldPath.equals(newPath) || deleted ? oldPath : newPath, created, deleted, hunks));
            } else {
                i++;
            }
        }
        if (files.isEmpty()) throw new DiffException("That does not look like a unified diff (no --- and +++ file headers).");
        return files;
    }

    /** "a/src/Foo.java\t2026-01-01" -> "src/Foo.java"; "/dev/null" stays. */
    static String headerPath(String raw) {
        String p = raw.split("\t")[0].trim();
        if (p.startsWith("\"") && p.endsWith("\"") && p.length() > 1) p = p.substring(1, p.length() - 1);
        if (p.equals("/dev/null")) return p;
        return p.replaceFirst("^[ab]/", "");
    }

    // ------------------------------------------------------------------ applying

    /** Returns the new file content. */
    public static String apply(String original, FileDiff diff) {
        if (diff.created() || diff.deleted()) throw new DiffException(diff.path() + ": creating or deleting files is not supported.");
        if (diff.hunks().isEmpty()) throw new DiffException(diff.path() + ": the diff has no changes in it.");
        boolean crlf = original.contains("\r\n");
        boolean endsWithNewline = original.endsWith("\n");
        String normalized = original.replace("\r\n", "\n");
        List<String> file = new ArrayList<>(List.of(normalized.split("\n", -1)));
        if (endsWithNewline && !file.isEmpty()) file.remove(file.size() - 1);   // the empty string after the last newline

        int shift = 0;   // how far earlier hunks moved the lines below them
        int n = 0;
        for (Hunk h : diff.hunks()) {
            n++;
            int at = locate(file, h, shift, diff.path(), n);
            List<String> old = h.oldBlock();
            List<String> replacement = new ArrayList<>();
            int cursor = at;
            for (Line l : h.lines()) {
                switch (l.kind()) {
                    case CONTEXT -> replacement.add(file.get(cursor++));    // keep the file's own text for unchanged lines
                    case DEL -> cursor++;
                    case ADD -> replacement.add(l.text());
                }
            }
            for (int k = 0; k < old.size(); k++) file.remove(at);
            file.addAll(at, replacement);
            shift += replacement.size() - old.size();
        }
        String eol = crlf ? "\r\n" : "\n";
        String result = String.join(eol, file) + (endsWithNewline ? eol : "");
        if (result.equals(original)) throw new DiffException(diff.path() + ": the diff would not change the file.");
        return result;
    }

    private static int locate(List<String> file, Hunk h, int shift, String path, int number) {
        List<String> old = h.oldBlock();
        boolean anchored = h.lines().stream().anyMatch(l -> l.kind() != Kind.ADD);
        if (!anchored) throw new DiffException(path + ": hunk " + number + " only adds lines and has no surrounding code to anchor it.");
        int expected = Math.max(0, h.oldStart() - 1 + shift);
        // Exact match (ignoring trailing spaces), then ignoring indentation: only trusted when unique.
        for (int mode = 0; mode < 2; mode++) {
            List<Integer> hits = matches(file, old, mode);
            if (hits.isEmpty()) continue;
            if (mode == 1 && hits.size() > 1) throw new DiffException(path + ": hunk " + number + " matches several places once indentation is ignored, so it was not applied.");
            int best = hits.get(0);
            int bestDist = Math.abs(best - expected);
            boolean tie = false;
            for (int k = 1; k < hits.size(); k++) {
                int d = Math.abs(hits.get(k) - expected);
                if (d < bestDist) { best = hits.get(k); bestDist = d; tie = false; }
                else if (d == bestDist) tie = true;
            }
            if (tie) throw new DiffException(path + ": hunk " + number + " matches two places equally well, so it was not applied.");
            return best;
        }
        throw new DiffException(path + ": hunk " + number + " does not match the current code (it has probably changed since the investigation).");
    }

    private static List<Integer> matches(List<String> file, List<String> block, int mode) {
        List<Integer> hits = new ArrayList<>();
        for (int i = 0; i + block.size() <= file.size(); i++) {
            boolean ok = true;
            for (int k = 0; k < block.size() && ok; k++) ok = same(file.get(i + k), block.get(k), mode);
            if (ok) hits.add(i);
        }
        return hits;
    }

    private static boolean same(String a, String b, int mode) {
        return mode == 0 ? a.stripTrailing().equals(b.stripTrailing()) : a.strip().equals(b.strip());
    }
}
