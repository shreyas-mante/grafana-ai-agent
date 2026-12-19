package com.pulseagent.deploy;

import com.pulseagent.config.JsonUtil;
import com.pulseagent.errors.ErrorGroup;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/** A deploy is only "worse" when a signal clearly moved. Quiet noise must never raise an alarm. */
class DeployGuardTest {

    static final Instant DEPLOYED = Instant.parse("2026-12-01T10:00:00Z");

    static ErrorGroup group(String id, String cls, long count, Instant firstSeen) {
        return new ErrorGroup(id, "checkout", "production", cls, "boom", "POST", "/pay", null, count, firstSeen, firstSeen.plusSeconds(60), List.of(), List.of(), "java");
    }

    @Test
    void errorRateNeedsToBeHighTripleTheUsualAndMeaningfullyHigher() {
        assertThat(DeployGuard.errorRateWorse(0.4, 72.9)).isTrue();
        assertThat(DeployGuard.errorRateWorse(0.0, 5.0)).isTrue();
        assertThat(DeployGuard.errorRateWorse(20, 70)).isTrue();
        assertThat(DeployGuard.errorRateWorse(0.4, 2.0)).isFalse();      // small in absolute terms
        assertThat(DeployGuard.errorRateWorse(0.0, 4.9)).isFalse();
        assertThat(DeployGuard.errorRateWorse(20, 25)).isFalse();        // already noisy, not tripled
        assertThat(DeployGuard.errorRateWorse(10, 14)).isFalse();
        assertThat(DeployGuard.errorRateWorse(3, 5.5)).isFalse();        // under 3 points higher and under triple
    }

    @Test
    void latencyNeedsToDoubleAndBeAtLeast200msSlower() {
        assertThat(DeployGuard.latencyWorse(0.042, 1.76)).isTrue();
        assertThat(DeployGuard.latencyWorse(1.0, 2.1)).isTrue();
        assertThat(DeployGuard.latencyWorse(0.1, 0.31)).isTrue();
        assertThat(DeployGuard.latencyWorse(0.5, 0.9)).isFalse();        // slower, but not double
        assertThat(DeployGuard.latencyWorse(0.05, 0.12)).isFalse();      // double, but only 70 ms
        assertThat(DeployGuard.latencyWorse(0.2, 0.2)).isFalse();
    }

    @Test
    void medianIgnoresSpikesAndGapsAndNeedsEnoughPoints() {
        assertThat(DeployGuard.median(Arrays.asList(1.0, 1.0, 1.0, 90.0, 1.0), 5)).contains(1.0);                // one spike does not move it
        assertThat(DeployGuard.median(Arrays.asList(4.0, 1.0, 3.0, 2.0), 3)).contains(2.5);
        assertThat(DeployGuard.median(Arrays.asList(1.0, Double.NaN, null, Double.POSITIVE_INFINITY, 2.0, 3.0), 3)).contains(2.0);
        assertThat(DeployGuard.median(Arrays.asList(1.0, 2.0), 3)).isEmpty();
        assertThat(DeployGuard.median(List.of(), 0)).isEmpty();
    }

    @Test
    void readsTheFirstSeriesOfAPrometheusAnswer() throws Exception {
        var data = JsonUtil.M.readTree("{\"result\":[{\"metric\":{},\"values\":[[1,\"0.5\"],[2,\"NaN\"],[3,\"2\"]]},{\"values\":[[1,\"9\"]]}]}");
        assertThat(DeployGuard.values(data)).hasSize(2).first().isEqualTo(0.5);
        assertThat(DeployGuard.values(JsonUtil.M.readTree("{\"result\":[]}"))).isEmpty();
    }

    @Test
    void oneBadSignalMakesTheDeployWorseAndSaysWhy() {
        var v = DeployGuard.decide(List.of(new DeployGuard.Signal("5xx error rate (%)", 0.4, 72.9, true), new DeployGuard.Signal("Latency (s)", 0.04, 0.05, false)), List.of(), null);
        assertThat(v.status()).isEqualTo(DeployGuard.Status.WORSE);
        assertThat(v.reasons()).containsExactly("5xx error rate (%) went from 0.400 to 72.9");
        assertThat(DeployGuard.decide(List.of(new DeployGuard.Signal("Latency (s)", 0.04, 0.05, false)), List.of(), null).status()).isEqualTo(DeployGuard.Status.OK);
        assertThat(DeployGuard.decide(List.of(), List.of(), null).status()).isEqualTo(DeployGuard.Status.UNKNOWN);
    }

    @Test
    void aNewRepeatingErrorAfterTheDeployIsEnoughOnItsOwn() {
        List<ErrorGroup> groups = List.of(
                group("err_old", "java.lang.IllegalStateException", 500, DEPLOYED.minusSeconds(86_400)),       // existed before the deploy
                group("err_quiet", "java.io.IOException", 3, DEPLOYED.plusSeconds(120)),                       // new but rare
                group("err_new", "com.acme.PoolExhaustedException", 212, DEPLOYED.plusSeconds(90)));           // new and repeating
        assertThat(DeployGuard.newErrors(groups, DEPLOYED)).extracting(ErrorGroup::id).containsExactly("err_new");

        var v = DeployGuard.evaluate(Optional.empty(), "checkout", DEPLOYED, DEPLOYED.plusSeconds(300), groups);
        assertThat(v.status()).isEqualTo(DeployGuard.Status.WORSE);
        assertThat(v.reasons()).containsExactly("New error after the deploy: PoolExhaustedException (212 times)");
        assertThat(v.topNewErrorId()).isEqualTo("err_new");
    }

    @Test
    void withoutPrometheusOrNewErrorsTheVerdictIsUnknownNotHealthy() {
        var v = DeployGuard.evaluate(Optional.empty(), "checkout", DEPLOYED, DEPLOYED.plusSeconds(300), List.of(group("err_old", "E", 500, DEPLOYED.minusSeconds(999))));
        assertThat(v.status()).isEqualTo(DeployGuard.Status.UNKNOWN);
        assertThat(v.note()).contains("Prometheus is not connected");
    }
}
