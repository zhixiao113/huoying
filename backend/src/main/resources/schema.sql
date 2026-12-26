CREATE TABLE IF NOT EXISTS news_item (
    game_id VARCHAR(48) NOT NULL,
    source_id VARCHAR(48) NOT NULL,
    item_id VARCHAR(96) NOT NULL,
    title VARCHAR(512) NOT NULL,
    published_ms BIGINT NOT NULL,
    detail_url VARCHAR(1024) NOT NULL,
    announcement BOOLEAN NOT NULL,
    activity_hint BOOLEAN NOT NULL,
    PRIMARY KEY (game_id, source_id, item_id)
);
CREATE INDEX IF NOT EXISTS news_latest ON news_item(game_id, published_ms DESC);
CREATE TABLE IF NOT EXISTS news_sync (
    game_id VARCHAR(48) NOT NULL,
    source_id VARCHAR(48) NOT NULL,
    attempted_ms BIGINT NOT NULL,
    success_ms BIGINT,
    last_ok BOOLEAN NOT NULL,
    PRIMARY KEY (game_id, source_id)
);
