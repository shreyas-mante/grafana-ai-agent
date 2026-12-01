package com.pulseagent.billing;

import com.pulseagent.llm.LlmException;

/** The workspace has used its monthly built-in AI allowance. */
public class AiQuotaException extends LlmException {
    public AiQuotaException(Plan plan) {
        super("This workspace has used its " + plan.label + " plan's built-in AI for this month. Upgrade for more, or add your own AI key in Connect.");
    }
}
