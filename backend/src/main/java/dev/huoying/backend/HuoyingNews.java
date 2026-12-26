package dev.huoying.backend;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.huoying.game.HuoyingGame;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

@Component
final class HuoyingNews implements NewsSource {
    private static final Logger log = LoggerFactory.getLogger(HuoyingNews.class);
    private static final String FEED = "https://apps.game.qq.com/wmp/v3.1/?p0=25&p1=searchNewsKeywordsList"
            + "&page=1&pagesize=10&order=sIdxTime&r0=cors&r1=NewsObj&type=iTag&id=";
    private static final String DETAILS = "https://hyrz.qq.com/web202003/newsDetails.html?aid=";
    private static final Pattern ACTIVITY = Pattern.compile("活动|限时|福利|庆典|签到|招募|返场");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss")
            .withResolverStyle(java.time.format.ResolverStyle.STRICT);
    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private final ObjectMapper mapper;

    HuoyingNews(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    @Override public String gameId() { return HuoyingGame.GAME_ID; }
    @Override public String id() { return "official"; }

    @Override
    public Batch fetch() throws IOException {
        // The public site uses 18812 for announcements and 18807 for latest articles.
        // 18813 includes tournament results and is not a general activity feed.
        return readPages(this::get);
    }

    private JsonNode get(int tag) throws IOException {
        var connection = (HttpURLConnection) URI.create(FEED + tag + "&source=web_ingame")
                .toURL().openConnection();
        connection.setConnectTimeout(5000);
        connection.setReadTimeout(8000);
        connection.setInstanceFollowRedirects(false);
        connection.setRequestProperty("Accept", "application/json");
        try {
            if (connection.getResponseCode() != 200) {
                throw new IOException("Official feed HTTP " + connection.getResponseCode());
            }
            try (var in = connection.getInputStream()) {
                byte[] bytes = in.readNBytes(MAX_BYTES + 1);
                if (bytes.length > MAX_BYTES) throw new IOException("Official feed too large");
                return mapper.readTree(bytes);
            }
        } finally {
            connection.disconnect();
        }
    }

    interface PageLoader {
        JsonNode load(int tag) throws IOException;
    }

    Batch readPages(PageLoader loader) throws IOException {
        Map<String, Item> items = new LinkedHashMap<>();
        boolean complete = true;
        for (int tag : new int[]{18812, 18807}) {
            try {
                JsonNode root = loader.load(tag);
                JsonNode results = root.path("msg").path("result");
                if (!root.path("status").isIntegralNumber() || root.path("status").asInt(-1) != 0
                        || !results.isArray() || results.isEmpty()) {
                    throw new IOException("Unexpected official feed format or empty result");
                }
                for (JsonNode row : results) {
                    try {
                        collect(row, tag == 18812, items);
                    } catch (IOException ex) {
                        complete = false;
                        log.warn("Skipping article from tag {}: {}", tag, ex.getMessage());
                    }
                }
            } catch (IOException ex) {
                complete = false;
                log.warn("Could not read official tag {}: {}", tag, ex.getMessage());
            }
        }
        if (items.isEmpty()) throw new IOException("No usable articles");
        return new Batch(List.copyOf(items.values()), complete);
    }

    private void collect(JsonNode row, boolean isAnnouncementList, Map<String, Item> items) throws IOException {
        String id = row.path("iNewsId").asText("");
        String title = row.path("sTitle").asText("").strip();
        if (!id.matches("[0-9]{1,24}") || title.isEmpty()) {
            throw new IOException("Missing article id or title");
        }
        boolean notice = isAnnouncementList || List.of(row.path("sTagIds").asText().split(",")).contains("18812");
        boolean activity = ACTIVITY.matcher(title).find();
        if (!notice && !activity) return;
        try {
            var time = LocalDateTime.parse(row.path("sCreated").asText(), TIME)
                    .atZone(ZoneId.of("Asia/Shanghai")).toInstant();
            items.putIfAbsent(id, new Item(id, title, time,
                    URI.create(DETAILS + id + "&pageType=0"), notice, activity));
        } catch (IllegalArgumentException | DateTimeParseException ex) {
            throw new IOException("Invalid article metadata", ex);
        }
    }
}
