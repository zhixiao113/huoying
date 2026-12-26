package dev.huoying.backend;

import dev.huoying.timer.CooldownRule;

import java.net.URI;
import java.util.List;

public record GameProfile(String id, String name, URI officialSite, URI newsPage, List<CooldownRule> rules) {
    public GameProfile {
        if (!id.matches("[a-z0-9-]{1,48}") || name.isBlank()) {
            throw new IllegalArgumentException("Invalid game metadata");
        }
        rules = List.copyOf(rules);
        if (rules.stream().anyMatch(rule -> !rule.gameId().equals(id))
                || rules.stream().map(CooldownRule::abilityId).distinct().count() != rules.size()) {
            throw new IllegalArgumentException("Mismatched game or duplicate ability");
        }
    }
}
