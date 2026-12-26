package dev.huoying.backend;

import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Component
record GameCatalog(List<GameProfile> games, List<NewsSource> sources) {
    GameCatalog {
        games = List.copyOf(games);
        sources = List.copyOf(sources);
        Set<String> gameIds = new HashSet<>();
        for (var game : games) {
            if (!gameIds.add(game.id())) throw new IllegalArgumentException("Duplicate game " + game.id());
        }
        Set<String> channels = new HashSet<>();
        for (var source : sources) {
            if (!gameIds.contains(source.gameId()) || !source.id().matches("[a-z0-9-]{1,48}")
                    || !channels.add(source.gameId() + "/" + source.id())) {
                throw new IllegalArgumentException("Unknown game or invalid source " + source.id());
            }
        }
    }
}
