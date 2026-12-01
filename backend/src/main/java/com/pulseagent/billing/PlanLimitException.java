package com.pulseagent.billing;

/** A plan limit was reached; the message tells the user how to upgrade. Returned as HTTP 402. */
public class PlanLimitException extends IllegalStateException {
    public PlanLimitException(String message) {
        super(message);
    }
}
