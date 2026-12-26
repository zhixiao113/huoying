package dev.huoying.backend;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.time.Instant;
import java.util.List;

@Repository
class NewsRepository {
    record Article(String sourceId, String id, String title, Instant publishedAt, URI url,
                   boolean announcement, boolean activityHint) {}
    record Sync(String sourceId, Instant lastAttempt, Instant lastSuccess, boolean lastOk) {}
    enum Category { ALL, ANNOUNCEMENT, ACTIVITY }

    private final JdbcTemplate db;

    NewsRepository(JdbcTemplate db) {
        this.db = db;
    }

    @Transactional
    public void save(NewsSource source, NewsSource.Batch batch, Instant now) {
        for (var item : batch.items()) {
            db.update("""
                    MERGE INTO news_item (game_id, source_id, item_id, title, published_ms, detail_url,
                                          announcement, activity_hint)
                    KEY(game_id, source_id, item_id) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                    """, source.gameId(), source.id(), item.id(), item.title(), item.publishedAt().toEpochMilli(),
                    item.url().toString(), item.announcement(), item.activityHint());
        }
        if (!batch.complete()) {
            failed(source, now);
            return;
        }
        db.update("""
                MERGE INTO news_sync (game_id, source_id, attempted_ms, success_ms, last_ok)
                KEY(game_id, source_id) VALUES (?, ?, ?, ?, TRUE)
                """, source.gameId(), source.id(), now.toEpochMilli(), now.toEpochMilli());
    }

    public void failed(NewsSource source, Instant now) {
        // Leave success_ms and previously published articles unchanged.
        db.update("""
                MERGE INTO news_sync (game_id, source_id, attempted_ms, last_ok)
                KEY(game_id, source_id) VALUES (?, ?, ?, FALSE)
                """, source.gameId(), source.id(), now.toEpochMilli());
    }

    public List<Sync> syncs(String gameId) {
        return db.query("""
                SELECT source_id, attempted_ms, success_ms, last_ok FROM news_sync
                WHERE game_id = ? ORDER BY source_id
                """, (row, n) -> {
            Long success = row.getObject("success_ms", Long.class);
            return new Sync(row.getString("source_id"), Instant.ofEpochMilli(row.getLong("attempted_ms")),
                    success == null ? null : Instant.ofEpochMilli(success), row.getBoolean("last_ok"));
        }, gameId);
    }

    public List<Article> latest(String gameId, Category category, int limit) {
        String filter = switch (category) {
            case ALL -> "";
            case ANNOUNCEMENT -> " AND announcement = TRUE";
            case ACTIVITY -> " AND activity_hint = TRUE";
        };
        return db.query("SELECT * FROM news_item WHERE game_id = ?" + filter
                        + " ORDER BY published_ms DESC, source_id, item_id DESC LIMIT ?",
                (row, n) -> new Article(row.getString("source_id"), row.getString("item_id"),
                        row.getString("title"), Instant.ofEpochMilli(row.getLong("published_ms")),
                        URI.create(row.getString("detail_url")), row.getBoolean("announcement"),
                        row.getBoolean("activity_hint")), gameId, limit);
    }
}
