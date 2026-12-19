package com.pulseagent.errors;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * Error event posted by a Linecause SDK or any HTTP client. Language-neutral: a JVM frame has a class,
 * a Python/Node/Go frame has a file path. Every field is bounded and pattern-checked.
 */
public record ErrorEventRequest(
        @NotBlank @Size(max = 100) @Pattern(regexp = "[A-Za-z0-9._-]+") String service,
        @Size(max = 50) @Pattern(regexp = "[A-Za-z0-9._-]*") String environment,
        @Size(max = 40) @Pattern(regexp = "([0-9a-f]{7,40})?") String commitSha,
        // Exception type: com.acme.PayError, ValueError, *errors.errorString, anyhow::Error ...
        @NotBlank @Size(max = 300) @Pattern(regexp = "[\\w.$:*<>/@+-]+") String exceptionClass,
        @Size(max = 4000) String message,
        @Size(max = 10) @Pattern(regexp = "[A-Z]*") String httpMethod,
        @Size(max = 300) String path,
        @NotNull @Size(max = 60) List<@Valid Frame> frames,
        @Size(max = 5) List<@Valid Cause> causes,
        /** Optional runtime hint: java, node, python, go, ruby, php, dotnet, rust ... */
        @Size(max = 20) @Pattern(regexp = "[a-z0-9+#.-]*") String language) {

    /** Older callers (and the Java SDK) do not send a language. */
    public ErrorEventRequest(String service, String environment, String commitSha, String exceptionClass, String message,
                             String httpMethod, String path, List<Frame> frames, List<Cause> causes) {
        this(service, environment, commitSha, exceptionClass, message, httpMethod, path, frames, causes, null);
    }

    /**
     * One stack frame. JVM: className + fileName ("Foo.java"). Others: fileName is the file path
     * (relative to the project root is best), methodName the function, className optional.
     */
    public record Frame(
            @Size(max = 300) @Pattern(regexp = "[\\w$<>.@*:+/()#,\\[\\]& -]*") String className,
            @Size(max = 300) @Pattern(regexp = "[\\w$<>.@*:+/()#,\\[\\]& -]*") String methodName,
            @Size(max = 300) @Pattern(regexp = "[\\w ./\\\\@+~$:()\\[\\]-]*") String fileName,
            @Min(-2) @Max(10_000_000) int lineNumber) {

        public Frame {
            className = className == null ? "" : className;
            methodName = methodName == null ? "" : methodName;
            fileName = fileName == null ? "" : fileName;
        }

        /** Human-readable location, e.g. "com.acme.Pay.charge(Pay.java:18)" or "charge(services/pay.py:18)". */
        public String label() {
            String fn = methodName.isEmpty() ? "" : methodName;
            if (className.isEmpty()) return fn + (fn.isEmpty() ? "" : "(") + fileName + ":" + lineNumber + (fn.isEmpty() ? "" : ")");
            return className + "." + fn + "(" + fileName + ":" + lineNumber + ")";
        }
    }

    public record Cause(
            @NotBlank @Size(max = 300) @Pattern(regexp = "[\\w.$:*<>/@+-]+") String exceptionClass,
            @Size(max = 2000) String message) {}
}
