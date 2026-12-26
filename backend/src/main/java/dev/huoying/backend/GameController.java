package dev.huoying.backend;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Locale;
import java.util.Map;

@RestController
@RequestMapping("/api/v1")
class GameController {
    record Feed(String gameId, boolean syncEnabled, List<NewsRepository.Sync> sources,
                List<NewsRepository.Article> items) {}

    private final GameCatalog catalog;
    private final NewsRepository news;
    private final boolean syncEnabled;

    GameController(GameCatalog catalog, NewsRepository news, @Value("${news.sync.enabled}") boolean syncEnabled) {
        this.catalog = catalog;
        this.news = news;
        this.syncEnabled = syncEnabled;
    }

    @GetMapping("/health")
    Map<String, String> health() {
        return Map.of("status", "UP");
    }

    @GetMapping("/games")
    List<GameProfile> games() {
        return catalog.games();
    }

    @GetMapping("/games/{gameId}/news")
    Feed news(@PathVariable String gameId, @RequestParam(defaultValue = "all") String category,
              @RequestParam(defaultValue = "20") int limit) {
        if (catalog.games().stream().noneMatch(game -> game.id().equals(gameId))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown game");
        }
        if (limit < 1 || limit > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "limit must be 1..100");
        }
        NewsRepository.Category selected;
        try {
            selected = NewsRepository.Category.valueOf(category.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use all, announcement or activity");
        }
        return new Feed(gameId, syncEnabled, news.syncs(gameId), news.latest(gameId, selected, limit));
    }
}
