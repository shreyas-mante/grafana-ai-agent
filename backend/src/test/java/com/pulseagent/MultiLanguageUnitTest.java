package com.pulseagent;

import com.pulseagent.code.CodeIntel;
import com.pulseagent.errors.ErrorEventRequest.Frame;
import com.pulseagent.errors.ErrorStore;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Stack frames from any language must map to the right file in the repository. */
class MultiLanguageUnitTest {

    static final List<String> REPO = List.of(
            "README.md",
            "backend/src/main/java/com/acme/pay/PaymentService.java",
            "app/services/payment.py",
            "app/main.py",
            "src/services/payment.ts",
            "src/index.ts",
            "cmd/server/main.go",
            "internal/pay/service.go",
            "lib/orders.rb",
            "packages/web/utils.ts",
            "packages/api/utils.ts");

    static CodeIntel.Resolved resolve(Frame f) {
        return CodeIntel.resolve(f, REPO).orElse(null);
    }

    @Test
    void jvmFramesStillResolveByPackageAndFile() {
        var r = resolve(new Frame("com.acme.pay.PaymentService", "charge", "PaymentService.java", 18));
        assertThat(r.path()).isEqualTo("backend/src/main/java/com/acme/pay/PaymentService.java");
        assertThat(r.approximate()).isFalse();
        // Inner classes and lambdas resolve to the outer file.
        assertThat(resolve(new Frame("com.acme.pay.PaymentService$Inner", "lambda$run$0", "PaymentService.java", 40)).path())
                .endsWith("PaymentService.java");
    }

    @Test
    void containerPathsFindTheRepositoryFile() {
        assertThat(resolve(new Frame("", "charge", "/app/app/services/payment.py", 31)).path()).isEqualTo("app/services/payment.py");
        assertThat(resolve(new Frame("", "main", "/srv/www/current/cmd/server/main.go", 12)).path()).isEqualTo("cmd/server/main.go");
        assertThat(resolve(new Frame("", "handler", "C:\\Users\\dev\\proj\\src\\services\\payment.ts", 7)).path()).isEqualTo("src/services/payment.ts");
        assertThat(resolve(new Frame("", "order", "file:///usr/src/app/lib/orders.rb", 9)).path()).isEqualTo("lib/orders.rb");
        assertThat(resolve(new Frame("", "charge", "services/payment.py", 5)).path()).isEqualTo("app/services/payment.py");
    }

    @Test
    void compiledJavaScriptMapsToTypeScriptAndIsMarkedApproximate() {
        var r = resolve(new Frame("", "charge", "/usr/src/app/dist/services/payment.js", 88));
        assertThat(r.path()).isEqualTo("src/services/payment.ts");
        assertThat(r.approximate()).isTrue();
        assertThat(resolve(new Frame("", "charge", "/app/src/services/payment.ts", 12)).approximate()).isFalse();
    }

    @Test
    void ambiguousOrUnknownFilesAreNotGuessed() {
        // utils.ts exists in two packages: a bare name must not pick one at random...
        assertThat(resolve(new Frame("", "f", "utils.ts", 3))).isNull();
        // ...but the folder disambiguates.
        assertThat(resolve(new Frame("", "f", "/app/packages/api/utils.ts", 3)).path()).isEqualTo("packages/api/utils.ts");
        assertThat(resolve(new Frame("", "f", "/app/other/thing.py", 3))).isNull();
        assertThat(resolve(new Frame("", "", "", 3))).isNull();
    }

    @Test
    void dependencyAndRuntimeFramesAreNeverTreatedAsYourCode() {
        List<Frame> node = List.of(
                new Frame("", "Layer.handle", "/app/node_modules/express/lib/router/layer.js", 95),
                new Frame("", "process", "node:internal/process/task_queues", 82),
                new Frame("", "charge", "/app/src/services/payment.ts", 12),
                new Frame("", "route", "/app/src/index.ts", 40));
        assertThat(ErrorStore.appFrames(node, List.of(), 2)).extracting(Frame::fileName)
                .containsExactly("/app/src/services/payment.ts", "/app/src/index.ts");

        List<Frame> py = List.of(
                new Frame("", "execute", "/usr/local/lib/python3.12/site-packages/django/db/backends/utils.py", 80),
                new Frame("", "charge", "/app/app/services/payment.py", 31));
        assertThat(ErrorStore.appFrames(py, List.of(), 1)).extracting(Frame::fileName).containsExactly("/app/app/services/payment.py");

        List<Frame> go = List.of(
                new Frame("", "ServeHTTP", "/usr/local/go/src/net/http/server.go", 2100),
                new Frame("", "Charge", "/src/internal/pay/service.go", 55));
        assertThat(ErrorStore.appFrames(go, List.of(), 1)).extracting(Frame::fileName).containsExactly("/src/internal/pay/service.go");
    }

    @Test
    void folderPrefixesNarrowTheFramesAndPackagePrefixesStillWorkForJava() {
        List<Frame> frames = List.of(
                new Frame("", "vendorHelper", "/app/shared/helper.ts", 4),
                new Frame("", "charge", "/app/src/services/payment.ts", 12));
        assertThat(ErrorStore.appFrames(frames, List.of("src/"), 1)).extracting(Frame::fileName).containsExactly("/app/src/services/payment.ts");

        List<Frame> jvm = List.of(
                new Frame("org.springframework.web.Servlet", "service", "Servlet.java", 10),
                new Frame("com.acme.pay.PaymentService", "charge", "PaymentService.java", 18));
        assertThat(ErrorStore.appFrames(jvm, List.of("com.acme"), 2)).extracting(Frame::className).containsExactly("com.acme.pay.PaymentService");
    }

    @Test
    void javaPrefixesDoNotHideOtherLanguagesInTheSameWorkspace() {
        // A company with a Java payment service (com.acme) and Node and Python services in one workspace.
        List<String> prefixes = List.of("com.acme");
        assertThat(ErrorStore.appFrames(List.of(new Frame("", "charge", "/app/src/pay.ts", 9)), prefixes, 1)).hasSize(1);
        assertThat(ErrorStore.appFrames(List.of(new Frame("", "create", "app/orders.py", 4)), prefixes, 1)).hasSize(1);
        assertThat(ErrorStore.appFrames(List.of(new Frame("org.springframework.X", "go", "X.java", 4)), prefixes, 1)).isEmpty();
        // ...and folder prefixes do not hide the Java service.
        List<String> mixed = List.of("com.acme", "src/");
        assertThat(ErrorStore.appFrames(List.of(new Frame("com.acme.Pay", "charge", "Pay.java", 18)), mixed, 1)).hasSize(1);
        assertThat(ErrorStore.appFrames(List.of(new Frame("", "f", "/app/shared/x.ts", 1)), mixed, 1)).isEmpty();
        assertThat(ErrorStore.appFrames(List.of(new Frame("", "f", "/app/src/x.ts", 1)), mixed, 1)).hasSize(1);
        assertThat(ErrorStore.appFrames(List.of(new Frame("", "f", "/app/src/x.ts", 1)), List.of("src/"), 1)).hasSize(1);
        assertThat(ErrorStore.appFrames(List.of(new Frame("com.other.Y", "f", "Y.java", 1)), List.of("src/"), 1)).hasSize(1);
    }

    @Test
    void framesAreLabelledForHumansInEveryLanguage() {
        assertThat(new Frame("com.acme.Pay", "charge", "Pay.java", 18).label()).isEqualTo("com.acme.Pay.charge(Pay.java:18)");
        assertThat(new Frame("", "charge", "app/services/payment.py", 31).label()).isEqualTo("charge(app/services/payment.py:31)");
        assertThat(new Frame(null, null, "main.go", 7).label()).isEqualTo("main.go:7");
    }
}
