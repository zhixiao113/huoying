package dev.huoying.backend;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.Instant;

@Component
@ConditionalOnProperty(name = "news.sync.enabled", havingValue = "true")
final class NewsSync {
    private static final Logger log = LoggerFactory.getLogger(NewsSync.class);
    private final GameCatalog catalog;
    private final NewsRepository repository;

    NewsSync(GameCatalog catalog, NewsRepository repository) {
        this.catalog = catalog;
        this.repository = repository;
    }

    @Scheduled(fixedDelayString = "${news.sync.delay-ms}")
    public void refresh() {
        for (var source : catalog.sources()) {
            try {
                var batch = source.fetch();
                if (batch.items().isEmpty()) throw new IOException("Empty result");
                repository.save(source, batch, Instant.now());
                log.info("Synced {}/{} ({} items, complete={})", source.gameId(), source.id(),
                        batch.items().size(), batch.complete());
            } catch (IOException | RuntimeException ex) {
                log.warn("Sync failed for {}/{} ({}). Keeping previous items.",
                        source.gameId(), source.id(), ex.toString());
                try {
                    repository.failed(source, Instant.now());
                } catch (RuntimeException writeFailure) {
                    log.error("Cannot persist failure for {}/{}", source.gameId(), source.id(), writeFailure);
                }
            }
        }
    }
}
