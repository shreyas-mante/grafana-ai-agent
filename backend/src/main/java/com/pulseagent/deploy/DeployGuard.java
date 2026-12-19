package com.pulseagent.deploy;

import com.fasterxml.jackson.databind.JsonNode;
import com.pulseagent.errors.ErrorGroup;
import com.pulseagent.integrations.PrometheusClient;
import com.pulseagent.investigation.MetricConventions;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Decides whether a deploy made things worse. Pure logic plus read-only Prometheus queries:
 * the typical (median) 5xx rate and latency in the 20 minutes before the deploy are compared with the
 * typical level since it, and brand-new errors reported by the SDK right after the deploy count too.
 * Deliberately conservative: a deploy is only called "worse" when a signal at least doubles or triples
 * AND moves by a meaningful absolute amount, so ordinary noise does not wake anyone up.
 */
public final class DeployGuard {
    private DeployGuard() {}

    public enum Status { OK, WORSE, UNKNOWN }

    public record Signal(String name, double before, double after, boolean bad) {}

    public record Verdict(Status status, List<Signal> signals, List<String> reasons, String note, String topNewErrorId) {}

    static final int MIN_BASELINE_POINTS = 5;
    static final int MIN_AFTER_POINTS = 3;
    static final int NEW_ERROR_MIN_COUNT = 10;

    // ------------------------------------------------------------------ rules (pure)

    /** 5xx rate in percent: at least 5%, at least triple the usual level, and at least 3 points higher. */
    public static boolean errorRateWorse(double before, double after) {
        return after >= Math.max(5.0, before * 3) && after - before >= 3.0;
    }

    /** Latency in seconds: at least double the usual level and at least 200 ms slower. */
    public static boolean latencyWorse(double before, double after) {
        return after >= before * 2 && after - before >= 0.2;
    }

    /** Median of the finite values, or empty when there are fewer than {@code min}. */
    public static Optional<Double> median(List<Double> values, int min) {
        double[] v = values.stream().filter(d -> d != null && !d.isNaN() && !d.isInfinite()).mapToDouble(Double::doubleValue).sorted().toArray();
        if (v.length < min || v.length == 0) return Optional.empty();
        return Optional.of(v.length % 2 == 1 ? v[v.length / 2] : (v[v.length / 2 - 1] + v[v.length / 2]) / 2);
    }

    /** Values of the first series of a Prometheus range-query result. */
    static List<Double> values(JsonNode data) {
        List<Double> out = new ArrayList<>();
        JsonNode first = data.path("result").path(0);
        for (JsonNode v : first.path("values")) {
            try {
                double d = Double.parseDouble(v.path(1).asText());
                if (!Double.isNaN(d) && !Double.isInfinite(d)) out.add(d);
            } catch (NumberFormatException ignored) {
                // skip NaN and the like
            }
        }
        return out;
    }

    /** Combines the signals into one verdict. */
    public static Verdict decide(List<Signal> signals, List<String> newErrors, String topNewErrorId) {
        List<String> reasons = new ArrayList<>();
        for (Signal s : signals) {
            if (s.bad()) reasons.add(s.name() + " went from " + fmt(s.before()) + " to " + fmt(s.after()));
        }
        reasons.addAll(newErrors);
        if (!reasons.isEmpty()) return new Verdict(Status.WORSE, signals, reasons, null, topNewErrorId);
        if (signals.isEmpty()) return new Verdict(Status.UNKNOWN, signals, reasons, "Not enough metric data to judge this deploy.", null);
        return new Verdict(Status.OK, signals, reasons, null, null);
    }

    static String fmt(double v) {
        if (Math.abs(v) >= 100) return String.valueOf(Math.round(v));
        if (Math.abs(v) >= 10) return String.format("%.1f", v);
        return String.format("%.3g", v);
    }

    /** SDK errors that first appeared after the deploy and keep repeating. */
    public static List<ErrorGroup> newErrors(List<ErrorGroup> groups, Instant deployedAt) {
        return groups.stream().filter(g -> !g.firstSeen().isBefore(deployedAt) && g.count() >= NEW_ERROR_MIN_COUNT).toList();
    }

    // ------------------------------------------------------------------ evaluation (talks to Prometheus)

    public static Verdict evaluate(Optional<PrometheusClient> prom, String service, Instant deployedAt, Instant now, List<ErrorGroup> serviceErrors) {
        List<Signal> signals = new ArrayList<>();
        String note = null;
        if (prom.isPresent()) {
            try {
                signals.addAll(metricSignals(prom.get(), service, deployedAt, now));
            } catch (Exception e) {
                note = "Metrics could not be read (" + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage().replaceAll("[\\r\\n]+", " ")) + ").";
            }
        } else {
            note = "Prometheus is not connected, so only new errors can be detected.";
        }
        List<ErrorGroup> fresh = newErrors(serviceErrors, deployedAt);
        List<String> newErrorText = fresh.stream().map(g -> "New error after the deploy: " + simple(g.exceptionClass()) + " (" + g.count() + " times)").toList();
        Verdict v = decide(signals, newErrorText, fresh.isEmpty() ? null : fresh.get(0).id());
        if (v.status() == Status.UNKNOWN && note != null) return new Verdict(Status.UNKNOWN, signals, v.reasons(), note, null);
        return v;
    }

    private static List<Signal> metricSignals(PrometheusClient prom, String service, Instant deployedAt, Instant now) {
        Set<String> names = new HashSet<>();
        prom.metricNames().forEach(n -> names.add(n.asText()));
        var plan = MetricConventions.plan(names, metric -> {
            try {
                Set<String> labels = new HashSet<>();
                prom.labelNames(metric).forEach(l -> labels.add(l.asText()));
                return labels;
            } catch (Exception e) {
                return Set.of();
            }
        }, service);
        long beforeStart = deployedAt.minus(Duration.ofMinutes(20)).getEpochSecond();
        long beforeEnd = deployedAt.minusSeconds(60).getEpochSecond();
        long afterStart = deployedAt.plusSeconds(60).getEpochSecond();
        long afterEnd = now.getEpochSecond();
        List<Signal> out = new ArrayList<>();
        for (MetricConventions.Probe p : plan.probes()) {
            boolean errors = p.title().startsWith("5xx");
            boolean latency = p.title().startsWith("p95") || p.title().startsWith("Average latency");
            if (!errors && !latency) continue;
            Optional<Double> before = median(values(prom.queryRange(p.query(), beforeStart, beforeEnd, 30)), MIN_BASELINE_POINTS);
            Optional<Double> after = median(values(prom.queryRange(p.query(), afterStart, afterEnd, 30)), MIN_AFTER_POINTS);
            if (before.isEmpty() || after.isEmpty()) continue;
            boolean bad = errors ? errorRateWorse(before.get(), after.get()) : latencyWorse(before.get(), after.get());
            out.add(new Signal(errors ? "5xx error rate (%)" : "Latency (s)", before.get(), after.get(), bad));
        }
        return out;
    }

    private static String simple(String cls) {
        int i = cls == null ? -1 : cls.lastIndexOf('.');
        return cls == null ? "error" : i >= 0 ? cls.substring(i + 1) : cls;
    }

}
