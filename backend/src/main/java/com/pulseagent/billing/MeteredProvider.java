package com.pulseagent.billing;

import com.pulseagent.llm.Llm;

import java.util.List;

/**
 * The built-in AI as seen by one workspace: checks the plan's monthly allowance before every
 * model call and records the tokens the provider reports afterwards.
 */
public class MeteredProvider implements Llm.Provider {

    private final Llm.Provider inner;
    private final String workspaceId;
    private final UsageService usage;

    public MeteredProvider(Llm.Provider inner, String workspaceId, UsageService usage) {
        this.inner = inner;
        this.workspaceId = workspaceId;
        this.usage = usage;
    }

    @Override public String name() { return "built-in"; }

    @Override public String model() { return inner.model(); }

    public boolean builtIn() { return true; }

    @Override
    public Llm.Session session(String system, List<Llm.ToolSpec> tools) {
        Llm.Session s = inner.session(system, tools);
        return new Llm.Session() {
            @Override public void user(String text) { s.user(text); }

            @Override public void assistant(String text) { s.assistant(text); }

            @Override public void toolResults(List<Llm.ToolResult> results) { s.toolResults(results); }

            @Override public Llm.Turn next(boolean allowTools) {
                if (!usage.aiAllowed(workspaceId)) throw new AiQuotaException(usage.plan(workspaceId));
                try {
                    return s.next(allowTools);
                } finally {
                    usage.addAiTokens(workspaceId, s.lastTokens());
                }
            }

            @Override public long lastTokens() { return s.lastTokens(); }
        };
    }
}
