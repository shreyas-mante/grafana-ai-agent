package com.pulseagent.investigation;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/**
 * Picks the golden-signal queries that fit what an application actually exposes. Spring/Micrometer,
 * OpenTelemetry, prom-client (Node), prometheus_client (Python, Flask, FastAPI, Django), Go and generic
 * HTTP exporters all name the same signals differently; the first convention found in the workspace's
 * Prometheus wins. Pure and deterministic, so it is unit-tested without a Prometheus.
 */
public final class MetricConventions {
    private MetricConventions() {}

    public record Probe(String title, String query) {}

    public record Plan(List<Probe> probes, List<String> notes) {}

    private record Counter(String name, List<String> statusLabels) {}

    private record Histogram(String bucket, double toSeconds) {}

    /** Request counters, best convention first. */
    private static final List<Counter> COUNTERS = List.of(
            new Counter("http_server_requests_seconds_count", List.of("status")),                                  // Spring Boot / Micrometer
            new Counter("http_server_request_duration_seconds_count", List.of("http_response_status_code")),       // OpenTelemetry (stable)
            new Counter("http_server_duration_milliseconds_count", List.of("http_status_code")),                   // OpenTelemetry (older)
            new Counter("http_request_duration_seconds_count", List.of("status_code", "code", "status")),          // prom-client, express-prom-bundle, Go
            new Counter("http_requests_total", List.of("status", "code", "status_code")),                          // Go, FastAPI instrumentator, generic
            new Counter("flask_http_request_total", List.of("status")),                                            // Flask
            new Counter("django_http_responses_total_by_status_total", List.of("status")),                         // Django
            new Counter("rails_requests_total", List.of("status", "code")),                                        // Rails (yabeda)
            new Counter("aspnetcore_http_server_request_duration_seconds_count", List.of("http_response_status_code")));

    private static final List<Histogram> HISTOGRAMS = List.of(
            new Histogram("http_server_requests_seconds_bucket", 1),
            new Histogram("http_server_request_duration_seconds_bucket", 1),
            new Histogram("http_server_duration_milliseconds_bucket", 0.001),
            new Histogram("http_request_duration_seconds_bucket", 1),
            new Histogram("http_request_duration_highr_seconds_bucket", 1),
            new Histogram("flask_http_request_duration_seconds_bucket", 1),
            new Histogram("django_http_requests_latency_seconds_by_view_method_bucket", 1),
            new Histogram("aspnetcore_http_server_request_duration_seconds_bucket", 1));

    /** Label matchers for the service, plus any extra matchers, as {a, b} (or "" when there are none). */
    static String sel(String service, String... extra) {
        List<String> m = new ArrayList<>();
        String job = service == null ? "" : service.replaceAll("[^A-Za-z0-9_-]", "");
        if (!job.isEmpty()) m.add("job=~\"(?i).*" + job + ".*\"");
        for (String e : extra) m.add(e);
        return m.isEmpty() ? "" : "{" + String.join(",", m) + "}";
    }

    /**
     * @param names  every metric name in the workspace's Prometheus
     * @param labels label names of a given metric (empty when unknown; the first candidate is then used)
     */
    public static Plan plan(Set<String> names, Function<String, Set<String>> labels, String service) {
        List<Probe> probes = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        String s = sel(service);

        Counter counter = COUNTERS.stream().filter(c -> names.contains(c.name())).findFirst().orElse(null);
        if (counter != null) {
            Set<String> have = labels.apply(counter.name());
            String status = counter.statusLabels().stream().filter(have::contains).findFirst().orElse(counter.statusLabels().get(0));
            String errs = sel(service, status + "=~\"5.*\"");
            probes.add(new Probe("Request rate (req/s)", "sum(rate(" + counter.name() + s + "[1m]))"));
            probes.add(new Probe("5xx error rate (%)", "100 * sum(rate(" + counter.name() + errs + "[1m])) / clamp_min(sum(rate(" + counter.name() + s + "[1m])), 1e-9)"));
        } else {
            notes.add("HTTP request metrics: none found. Linecause looked for Spring/Micrometer, OpenTelemetry, Node (prom-client), Python (Flask, FastAPI, Django), Go and ASP.NET names.");
        }

        Histogram h = HISTOGRAMS.stream().filter(x -> names.contains(x.bucket())).findFirst().orElse(null);
        if (h != null) {
            String scale = h.toSeconds() == 1 ? "" : " * " + h.toSeconds();
            probes.add(new Probe("p95 latency (s)", "histogram_quantile(0.95, sum by (le) (rate(" + h.bucket() + s + "[1m])))" + scale));
        } else if (counter != null) {
            String base = counter.name().replaceFirst("_count$", "");
            if (names.contains(base + "_sum") && counter.name().endsWith("_count")) {
                String scale = counter.name().contains("milliseconds") ? " * 0.001" : "";
                probes.add(new Probe("Average latency (s)", "sum(rate(" + base + "_sum" + s + "[1m])) / clamp_min(sum(rate(" + counter.name() + s + "[1m])), 1e-9)" + scale));
            }
        }

        // Saturation: whichever of these the app exposes.
        if (names.contains("hikaricp_connections_active") && names.contains("hikaricp_connections_max")) {
            probes.add(new Probe("Connection pool usage (%)", "100 * max(hikaricp_connections_active" + s + ") / clamp_min(max(hikaricp_connections_max" + s + "), 1)"));
        } else if (names.contains("demo_db_pool_active") && names.contains("demo_db_pool_max")) {
            probes.add(new Probe("Connection pool usage (%)", "100 * max(demo_db_pool_active" + s + ") / clamp_min(max(demo_db_pool_max" + s + "), 1)"));
        }
        if (names.contains("process_cpu_seconds_total")) {
            probes.add(new Probe("CPU (cores)", "sum(rate(process_cpu_seconds_total" + s + "[1m]))"));
        } else if (names.contains("process_cpu_usage")) {
            probes.add(new Probe("CPU usage (%)", "100 * max(process_cpu_usage" + s + ")"));
        }
        if (names.contains("process_resident_memory_bytes")) {
            probes.add(new Probe("Memory (MB)", "max(process_resident_memory_bytes" + s + ") / 1048576"));
        } else if (names.contains("jvm_memory_used_bytes")) {
            probes.add(new Probe("JVM heap (MB)", "sum(jvm_memory_used_bytes" + sel(service, "area=\"heap\"") + ") / 1048576"));
        }
        if (names.contains("nodejs_eventloop_lag_seconds")) probes.add(new Probe("Node event loop lag (s)", "max(nodejs_eventloop_lag_seconds" + s + ")"));
        if (names.contains("go_goroutines")) probes.add(new Probe("Goroutines", "max(go_goroutines" + s + ")"));
        return new Plan(probes, notes);
    }
}
