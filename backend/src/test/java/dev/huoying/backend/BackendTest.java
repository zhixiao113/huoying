package dev.huoying.backend;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class BackendTest {
    private static final HttpClient client = HttpClient.newHttpClient();
    private static final String NEWS = "games/huoying/news";
    private static ServletWebServerApplicationContext context;
    private static String base;
    private static NewsRepository data;
    private static ObjectMapper mapper;

    @BeforeAll
    static void start() {
        context = (ServletWebServerApplicationContext) SpringApplication.run(BackendApplication.class,
                "--server.port=0", "--news.sync.enabled=false", "--spring.datasource.url=jdbc:h2:mem:integration");
        base = "http://127.0.0.1:" + context.getWebServer().getPort() + "/api/v1/";
        data = context.getBean(NewsRepository.class);
        mapper = context.getBean(ObjectMapper.class);
    }

    @AfterAll
    static void stop() {
        if (context != null) context.close();
    }

    private JsonNode get(String path, int status) throws Exception {
        var req = HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofSeconds(5)).build();
        var response = client.send(req, HttpResponse.BodyHandlers.ofString());
        assertEquals(status, response.statusCode(), response.body());
        return mapper.readTree(response.body());
    }

    @Test
    void servesGameMetadataAndRejectsUnknownGamesAndFilters() throws Exception {
        assertEquals("UP", get("health", 200).path("status").asText());
        JsonNode game = get("games", 200).get(0);
        assertEquals("huoying", game.path("id").asText());
        assertEquals(15000, game.path("rules").get(0).path("durationMs").asInt());
        get("games/other/news", 404);
        get(NEWS + "?category=unknown", 400);
        get(NEWS + "?limit=101", 400);
        get(NEWS + "?limit=zero", 400);
    }

    private static NewsSource.Item item(String id, String title, int second, boolean activity) {
        return new NewsSource.Item(id, title, Instant.ofEpochSecond(second),
                URI.create("https://example.org/" + id), true, activity);
    }

    @Test
    void persistsEditsWithoutDuplicatesAndServesCachedNewsAfterPartialAndTotalFailure() throws Exception {
        var game = context.getBean(GameProfile.class);
        var source = new NewsSource() {
            @Override public String id() { return "offline-test"; }
            @Override public String gameId() { return game.id(); }
            @Override public Batch fetch() throws IOException { throw new IOException("simulated outage"); }
        };
        Instant success = Instant.parse("2026-01-02T00:00:00Z");
        var first = new NewsSource.Batch(List.of(item("1", "公告", 1, false)), true);
        data.save(source, first, success);
        data.save(source, first, success);
        var before = get(NEWS, 200);
        assertEquals(1, before.path("items").size());
        assertTrue(before.path("sources").get(0).path("lastOk").asBoolean());

        data.save(source, new NewsSource.Batch(List.of(item("1", "修订公告", 1, false),
                item("2", "活动", 2, true)), false), success.plusSeconds(10));
        var partial = get(NEWS + "?limit=1", 200);
        assertEquals(1, partial.path("items").size());
        assertEquals("2", partial.path("items").get(0).path("id").asText());
        assertFalse(partial.path("sources").get(0).path("lastOk").asBoolean(true));

        var catalog = new GameCatalog(List.of(game), List.of(source));
        new NewsSync(catalog, data).refresh();
        var after = get(NEWS + "?category=announcement", 200);
        assertEquals(2, after.path("items").size());
        assertEquals("修订公告", after.path("items").get(1).path("title").asText());
        assertEquals(success.toString(), after.path("sources").get(0).path("lastSuccess").asText());
        assertFalse(after.path("sources").get(0).path("lastOk").asBoolean(true));
        assertEquals(1, get(NEWS + "?category=activity", 200).path("items").size());
        assertTrue(data.latest("another-game", NewsRepository.Category.ALL, 10).isEmpty());
    }
}
