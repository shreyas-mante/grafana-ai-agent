package com.pulseagent.billing;

import java.util.Locale;
import java.util.Optional;

/**
 * The three plans. Every paid plan has every feature; plans differ in how much built-in AI,
 * how many investigations per month and how many members a workspace gets.
 * AI tokens count only the built-in AI; a workspace's own AI key is never limited.
 */
public enum Plan {
    FREE("Free", 0, 150_000, 30, 1),
    PRO("Pro", 899, 3_000_000, 500, 5),
    TEAM("Team", 2499, 15_000_000, 3000, 50);

    public final String label;
    public final int priceInr;
    public final long aiTokensPerMonth;
    public final int investigationsPerMonth;
    public final int members;

    Plan(String label, int priceInr, long aiTokensPerMonth, int investigationsPerMonth, int members) {
        this.label = label;
        this.priceInr = priceInr;
        this.aiTokensPerMonth = aiTokensPerMonth;
        this.investigationsPerMonth = investigationsPerMonth;
        this.members = members;
    }

    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static Optional<Plan> of(String id) {
        if (id == null) return Optional.empty();
        for (Plan p : values()) if (p.id().equalsIgnoreCase(id.trim())) return Optional.of(p);
        return Optional.empty();
    }
}
