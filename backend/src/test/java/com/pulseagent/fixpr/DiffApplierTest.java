package com.pulseagent.fixpr;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DiffApplierTest {

    static final String SERVICE = String.join("\n",
            "package com.demo.payment;",
            "",
            "public class PaymentService {",
            "",
            "    /** Runs authorization and the receipt write in one unit of work. */",
            "    public String charge(long amountCents) {",
            "        pool.acquire();",
            "        try {",
            "            String authId = gateway.authorize(amountCents);",
            "            saveReceipt(authId, amountCents);",
            "            return authId;",
            "        } finally {",
            "            pool.release();",
            "        }",
            "    }",
            "}",
            "");

    static final String FIX = String.join("\n",
            "--- a/demo-app/src/main/java/com/demo/payment/PaymentService.java",
            "+++ b/demo-app/src/main/java/com/demo/payment/PaymentService.java",
            "@@ -6,8 +6,8 @@ public class PaymentService {",
            "     public String charge(long amountCents) {",
            "+        String authId = gateway.authorize(amountCents);",
            "         pool.acquire();",
            "         try {",
            "-            String authId = gateway.authorize(amountCents);",
            "             saveReceipt(authId, amountCents);",
            "             return authId;",
            "         } finally {",
            "");

    @Test
    void parsesFilesAndCountsChanges() {
        var files = DiffApplier.parse(FIX);
        assertThat(files).hasSize(1);
        assertThat(files.get(0).path()).isEqualTo("demo-app/src/main/java/com/demo/payment/PaymentService.java");
        assertThat(files.get(0).additions()).isEqualTo(1);
        assertThat(files.get(0).deletions()).isEqualTo(1);
        assertThat(files.get(0).created()).isFalse();
    }

    @Test
    void appliesTheDemoFixAndKeepsEverythingElse() {
        String out = DiffApplier.apply(SERVICE, DiffApplier.parse(FIX).get(0));
        assertThat(out).contains("        String authId = gateway.authorize(amountCents);\n        pool.acquire();\n        try {\n            saveReceipt(authId, amountCents);");
        assertThat(out).doesNotContain("            String authId");
        assertThat(out).startsWith("package com.demo.payment;").endsWith("}\n");
        assertThat(out.lines().count()).isEqualTo(SERVICE.lines().count());
    }

    @Test
    void wrongLineNumbersAndCountsInTheHunkHeaderAreTolerated() {
        String shifted = FIX.replace("@@ -6,8 +6,8 @@", "@@ -60,3 +61,9 @@");
        assertThat(DiffApplier.apply(SERVICE, DiffApplier.parse(shifted).get(0))).contains("authorize(amountCents);\n        pool.acquire();");
        String drifted = "// added above\n// and above\n" + SERVICE;     // the file moved down two lines since the diff was made
        assertThat(DiffApplier.apply(drifted, DiffApplier.parse(FIX).get(0))).contains("authorize(amountCents);\n        pool.acquire();");
    }

    @Test
    void keepsWindowsLineEndingsAndTheMissingFinalNewline() {
        String crlf = SERVICE.replace("\n", "\r\n");
        String out = DiffApplier.apply(crlf, DiffApplier.parse(FIX).get(0));
        assertThat(out).contains("authorize(amountCents);\r\n        pool.acquire();\r\n").doesNotContain("\n        pool.acquire();\n");
        assertThat(out.replace("\r\n", "")).doesNotContain("\n");
        String noFinal = SERVICE.substring(0, SERVICE.length() - 1);
        assertThat(DiffApplier.apply(noFinal, DiffApplier.parse(FIX).get(0))).endsWith("}");
    }

    @Test
    void anAiThatStrippedBlankContextSpacesOrChangedIndentationStillApplies() {
        String stripped = FIX.replace("@@ -6,8 +6,8 @@ public class PaymentService {", "@@ -5,9 +5,9 @@");
        assertThat(DiffApplier.apply(SERVICE, DiffApplier.parse(stripped).get(0))).contains("authorize");
        // Same code but indented with tabs in the real file: matched ignoring indentation because it is unique.
        String tabs = SERVICE.replace("        ", "\t\t").replace("    ", "\t");
        assertThat(DiffApplier.apply(tabs, DiffApplier.parse(FIX).get(0))).contains("authorize(amountCents);");
    }

    @Test
    void refusesWhatItCannotPlaceWithConfidence() {
        var diff = DiffApplier.parse(FIX).get(0);
        assertThatThrownBy(() -> DiffApplier.apply(SERVICE.replace("pool.acquire();", "pool.take();"), diff))
                .isInstanceOf(DiffApplier.DiffException.class).hasMessageContaining("does not match the current code");
        // The same block twice, equally far from the header: ambiguous, so not applied.
        String twice = String.join("\n", "a", "x", "y", "z", "b", "x", "y", "z", "c");
        var amb = DiffApplier.parse("--- a/f.txt\n+++ b/f.txt\n@@ -4,1 +4,1 @@\n x\n-y\n+Y\n z\n").get(0);
        assertThatThrownBy(() -> DiffApplier.apply(twice, amb)).hasMessageContaining("equally well");
        var onlyAdds = DiffApplier.parse("--- a/f.txt\n+++ b/f.txt\n@@ -1,0 +1,1 @@\n+new line\n").get(0);
        assertThatThrownBy(() -> DiffApplier.apply("a\nb\n", onlyAdds)).hasMessageContaining("anchor");
        var noop = DiffApplier.parse("--- a/f.txt\n+++ b/f.txt\n@@ -1,1 +1,1 @@\n-a\n+a\n").get(0);
        assertThatThrownBy(() -> DiffApplier.apply("a\n", noop)).hasMessageContaining("would not change");
    }

    @Test
    void newAndDeletedFilesAreNotSupportedAndGarbageIsRejected() {
        var created = DiffApplier.parse("--- /dev/null\n+++ b/NewFile.java\n@@ -0,0 +1,2 @@\n+class A {}\n+\n").get(0);
        assertThat(created.created()).isTrue();
        assertThatThrownBy(() -> DiffApplier.apply("", created)).hasMessageContaining("not supported");
        assertThatThrownBy(() -> DiffApplier.parse("just some words")).isInstanceOf(DiffApplier.DiffException.class);
        assertThatThrownBy(() -> DiffApplier.parse("   ")).isInstanceOf(DiffApplier.DiffException.class);
    }

    @Test
    void severalHunksAndSeveralFilesApplyInOrder() {
        String file = String.join("\n", "l1", "l2", "l3", "l4", "l5", "l6", "l7", "l8", "l9", "l10", "");
        String diff = "--- a/one.txt\n+++ b/one.txt\n@@ -1,3 +1,4 @@\n l1\n+l1b\n l2\n l3\n@@ -8,3 +9,3 @@\n l8\n-l9\n+L9\n l10\n"
                + "--- a/two.txt\n+++ b/two.txt\n@@ -1,1 +1,1 @@\n-x\n+y\n";
        var files = DiffApplier.parse(diff);
        assertThat(files).extracting(DiffApplier.FileDiff::path).containsExactly("one.txt", "two.txt");
        assertThat(DiffApplier.apply(file, files.get(0))).isEqualTo(String.join("\n", "l1", "l1b", "l2", "l3", "l4", "l5", "l6", "l7", "l8", "L9", "l10", ""));
        assertThat(DiffApplier.apply("x\n", files.get(1))).isEqualTo("y\n");
    }

    @Test
    void aRemovedLineThatLooksLikeAFileHeaderIsStillALine() {
        // "-- comment" removed from an SQL file is written "--- comment"; it is not a file header.
        String sql = "select 1;\n-- old comment\nselect 2;\n";
        var f = DiffApplier.parse("--- a/q.sql\n+++ b/q.sql\n@@ -1,3 +1,3 @@\n select 1;\n--- old comment\n+-- new comment\n select 2;\n");
        assertThat(f).hasSize(1);
        assertThat(DiffApplier.apply(sql, f.get(0))).isEqualTo("select 1;\n-- new comment\nselect 2;\n");
    }
}
