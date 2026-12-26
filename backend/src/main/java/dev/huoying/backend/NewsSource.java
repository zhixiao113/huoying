package dev.huoying.backend;

import java.io.IOException;
import java.net.URI;
import java.time.Instant;
import java.util.List;

/** A provider owns its remote URL, parsing and classification. Clients can only query stored data. */
public interface NewsSource {
    String gameId();
    String id();
    Batch fetch() throws IOException;

    record Batch(List<Item> items, boolean complete) {
        public Batch { items = List.copyOf(items); }
    }

    record Item(String id, String title, Instant publishedAt, URI url,
                boolean announcement, boolean activityHint) {
        public Item {
            if (id.isBlank() || id.length() > 96 || title.isBlank() || title.length() > 512
                    || publishedAt == null || !"https".equals(url.getScheme()) || url.getHost() == null
                    || url.toString().length() > 1024 || (!announcement && !activityHint)) {
                throw new IllegalArgumentException("Invalid news item");
            }
        }
    }
}
