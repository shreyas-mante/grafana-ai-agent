package com.pulseagent.llm;

import com.pulseagent.billing.MeteredProvider;
import com.pulseagent.billing.UsageService;
import com.pulseagent.config.AppProperties;
import org.springframework.beans.factory.annotation.Value;
import com.pulseagent.tenant.SettingsService;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Builds the AI provider for a workspace: its own key if it configured one (never limited),
 * otherwise the built-in AI on the operator's key, metered against the workspace's plan.
 */
@Component
public class LlmFactory {

    private record Cached(String fingerprint, Llm.Provider provider) {}

    private final SettingsService settings;
    private final AppProperties props;
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();
    private final UsageService usage;
    private final String builtinModel;

    public LlmFactory(SettingsService settings, AppProperties props, UsageService usage,
                      @Value("${app.llm.builtin-model:gemini-flash-lite-latest}") String builtinModel) {
        this.settings = settings;
        this.props = props;
        this.usage = usage;
        this.builtinModel = builtinModel;
    }

    /** True when the workspace uses the built-in (metered) AI rather than its own key. */
    public boolean usesBuiltIn(String ws) {
        return forWorkspace(ws).map(p -> p instanceof MeteredProvider).orElse(false);
    }

    public Optional<Llm.Provider> forWorkspace(String ws) {
        String fp = settings.fingerprint(ws, "llm.provider", "llm.model", "llm.apiKey", "llm.baseUrl");
        Cached c = cache.get(ws);
        if (c != null && c.fingerprint().equals(fp)) return Optional.ofNullable(c.provider());
        Llm.Provider p = build(ws);
        cache.put(ws, new Cached(fp, p));
        return Optional.ofNullable(p);
    }

    /** The Gemini client for embeddings, when this workspace uses Gemini. */
    public Optional<GeminiClient> geminiFor(String ws) {
        return forWorkspace(ws).filter(p -> p instanceof GeminiClient).map(p -> (GeminiClient) p);
    }

    private Llm.Provider build(String ws) {
        Llm.Provider own = buildOwn(ws);
        if (own != null) return own;
        if (!props.llm().configured()) return null;
        return new MeteredProvider(new GeminiClient(props.llm().apiKey(), builtinModel, props.llm().embeddingModel()), ws, usage);
    }

    private Llm.Provider buildOwn(String ws) {
        String provider = settings.getOr(ws, "llm.provider", "none");
        String key = settings.get(ws, "llm.apiKey");
        String model = settings.get(ws, "llm.model");
        return switch (provider) {
            case "gemini" -> key == null || key.isBlank() ? null : new GeminiClient(key, model, props.llm().embeddingModel());
            case "anthropic" -> key == null || key.isBlank() ? null : new AnthropicProvider(key, model);
            case "openai" -> {
                String base = settings.get(ws, "llm.baseUrl");
                boolean local = base != null && settings.allowPrivate(ws, "llm.baseUrl");
                // Local servers such as Ollama need no key; hosted APIs do.
                if ((key == null || key.isBlank()) && !local) yield null;
                yield new OpenAiCompatibleProvider(base, key, model, local);
            }
            default -> null;
        };
    }
}
