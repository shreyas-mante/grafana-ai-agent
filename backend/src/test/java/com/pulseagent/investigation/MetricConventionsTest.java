package com.pulseagent.investigation;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** The golden-signal queries must follow whatever the application's metrics library exposes. */
class MetricConventionsTest {

    static MetricConventions.Plan plan(Set<String> names, Set<String> labels, String svc) {
        return MetricConventions.plan(names, m -> labels, svc);
    }

    static List<String> titles(MetricConventions.Plan p) {
        return p.probes().stream().map(MetricConventions.Probe::title).toList();
    }

    static String query(MetricConventions.Plan p, String title) {
        return p.probes().stream().filter(x -> x.title().equals(title)).findFirst().orElseThrow().query();
    }

    @Test
    void springBootMicrometerKeepsWorkingAsBefore() {
        var p = plan(Set.of("http_server_requests_seconds_count", "http_server_requests_seconds_bucket", "hikaricp_connections_active",
                "hikaricp_connections_max", "process_cpu_usage", "jvm_memory_used_bytes"), Set.of("status", "uri"), "payment-service");
        assertThat(titles(p)).containsExactly("Request rate (req/s)", "5xx error rate (%)", "p95 latency (s)", "Connection pool usage (%)", "CPU usage (%)", "JVM heap (MB)");
        assertThat(query(p, "5xx error rate (%)")).contains("http_server_requests_seconds_count{job=~\"(?i).*payment-service.*\",status=~\"5.*\"}");
        assertThat(p.notes()).isEmpty();
    }

    @Test
    void nodePromClientIsRecognised() {
        var p = plan(Set.of("http_request_duration_seconds_count", "http_request_duration_seconds_bucket", "process_cpu_seconds_total",
                "process_resident_memory_bytes", "nodejs_eventloop_lag_seconds"), Set.of("status_code", "method", "route"), "api");
        assertThat(titles(p)).containsExactly("Request rate (req/s)", "5xx error rate (%)", "p95 latency (s)", "CPU (cores)", "Memory (MB)", "Node event loop lag (s)");
        assertThat(query(p, "5xx error rate (%)")).contains("status_code=~\"5.*\"");
    }

    @Test
    void statusLabelIsTakenFromTheMetricNotGuessed() {
        // Go promhttp usually labels the status "code"; the plan must not use "status".
        var p = plan(Set.of("http_requests_total", "go_goroutines", "process_resident_memory_bytes"), Set.of("code", "method"), null);
        assertThat(query(p, "5xx error rate (%)")).contains("{code=~\"5.*\"}").doesNotContain("status=");
        assertThat(query(p, "Request rate (req/s)")).isEqualTo("sum(rate(http_requests_total[1m]))");
        assertThat(titles(p)).contains("Goroutines", "Memory (MB)");
    }

    @Test
    void openTelemetryMillisecondHistogramsAreConvertedToSeconds() {
        var p = plan(Set.of("http_server_duration_milliseconds_count", "http_server_duration_milliseconds_bucket"), Set.of("http_status_code"), "svc");
        assertThat(query(p, "p95 latency (s)")).endsWith("* 0.001");
        assertThat(query(p, "5xx error rate (%)")).contains("http_status_code=~\"5.*\"");
    }

    @Test
    void pythonFrameworksAreRecognised() {
        var flask = plan(Set.of("flask_http_request_total", "flask_http_request_duration_seconds_bucket"), Set.of("status", "method"), "shop");
        assertThat(titles(flask)).contains("Request rate (req/s)", "5xx error rate (%)", "p95 latency (s)");
        var fastapi = plan(Set.of("http_requests_total", "http_request_duration_highr_seconds_bucket"), Set.of("status", "method", "handler"), "shop");
        assertThat(query(fastapi, "p95 latency (s)")).contains("http_request_duration_highr_seconds_bucket");
    }

    @Test
    void summariesFallBackToAverageLatencyWhenThereIsNoHistogram() {
        var p = plan(Set.of("http_request_duration_seconds_count", "http_request_duration_seconds_sum"), Set.of("code"), null);
        assertThat(titles(p)).contains("Average latency (s)");
        assertThat(titles(p)).doesNotContain("p95 latency (s)");
    }

    @Test
    void anAppWithNoHttpMetricsGetsAnHonestNoteInsteadOfFakeZeros() {
        var p = plan(Set.of("up", "process_cpu_seconds_total"), Set.of(), "svc");
        assertThat(titles(p)).containsExactly("CPU (cores)");
        assertThat(p.notes()).singleElement().asString().contains("none found").contains("Spring").contains("Python");
    }

    @Test
    void serviceNamesCannotInjectPromQl() {
        var p = plan(Set.of("http_requests_total"), Set.of("code"), "x\"}) or vector(1) #");
        assertThat(query(p, "Request rate (req/s)")).isEqualTo("sum(rate(http_requests_total{job=~\"(?i).*xorvector1.*\"}[1m]))");
    }
}
