package com.pulseagent.fixpr;

import com.fasterxml.jackson.databind.JsonNode;
import com.pulseagent.config.JsonUtil;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/** The fix shown in the live demo must apply to the real demo-app code, so the demo never advertises a fix that does not work. */
class DemoFixAppliesTest {

    @Test
    void theDemosSuggestedDiffAppliesCleanlyToTheRealPaymentService() throws Exception {
        JsonNode demo = JsonUtil.M.readTree(DemoFixAppliesTest.class.getResourceAsStream("/demo/investigation.json"));
        String diff = demo.path("report").path("suggestedFix").path("diff").asText();
        var files = DiffApplier.parse(diff);
        assertThat(files).hasSize(1);
        assertThat(FixPrService.blocked(files.get(0).path())).isNull();

        Path real = Path.of("..", files.get(0).path());
        assertThat(real).exists();
        String original = Files.readString(real);
        String fixed = DiffApplier.apply(original, files.get(0));

        // The gateway is called first; the connection is held only for the receipt write.
        int authorize = fixed.indexOf("gateway.authorize(amountCents)");
        int acquire = fixed.indexOf("pool.acquire()");
        int save = fixed.indexOf("saveReceipt(authId, amountCents)");
        assertThat(authorize).isPositive().isLessThan(acquire);
        assertThat(acquire).isLessThan(save);
        assertThat(fixed.lines().count()).isEqualTo(original.lines().count());
        assertThat(fixed.split("gateway.authorize\\(amountCents\\)", -1)).hasSize(2);   // still exactly one call to the gateway
    }
}
