package dev.huoying.backend;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.MediaType;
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

    private JsonNode post(String path, String body, int status) throws Exception {
        var req = HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofSeconds(5))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        var response = client.send(req, HttpResponse.BodyHandlers.ofString());
        assertEquals(status, response.statusCode(), response.body());
        return response.body().isBlank() ? mapper.createObjectNode() : mapper.readTree(response.body());
    }

    private HttpResponse<String> raw(String method, String path, String body, String contentType) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofSeconds(5));
        if (contentType != null) builder.header("Content-Type", contentType);
        HttpRequest request = switch (method) {
            case "GET" -> builder.GET().build();
            case "POST" -> builder.POST(HttpRequest.BodyPublishers.ofString(body == null ? "" : body)).build();
            case "DELETE" -> builder.DELETE().build();
            default -> throw new IllegalArgumentException("Unsupported test method");
        };
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private int delete(String path) throws Exception {
        var req = HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofSeconds(5))
                .DELETE().build();
        return client.send(req, HttpResponse.BodyHandlers.ofString()).statusCode();
    }

    @Test
    void servesGameMetadataAndRejectsUnknownGamesAndFilters() throws Exception {
        assertEquals("UP", get("health", 200).path("status").asText());
        assertTrue(get("health", 200).path("offline").asBoolean());
        JsonNode game = get("games", 200).path("items").get(0);
        assertEquals("huoying", game.path("id").asText());
        assertEquals(15000, game.path("abilities").get(0).path("durationMs").asInt());
        get("games/other/news", 404);
        get(NEWS + "?category=unknown", 400);
        get(NEWS + "?limit=101", 400);
        get(NEWS + "?limit=zero", 400);
    }

    @Test
    void declaresUtf8JsonForApiBodies() throws Exception {
        HttpResponse<String> health = raw("GET", "health", null, null);
        assertEquals(200, health.statusCode());
        assertJsonUtf8(health);

        HttpResponse<String> error = raw("POST", "sessions", "{\"gameId\":\"huoying\"}", "text/plain");
        assertEquals(415, error.statusCode());
        assertJsonUtf8(error);
    }

    private static void assertJsonUtf8(HttpResponse<String> response) {
        MediaType contentType = MediaType.parseMediaType(response.headers().firstValue("Content-Type").orElseThrow());
        assertTrue(MediaType.APPLICATION_JSON.isCompatibleWith(contentType));
        assertEquals(java.nio.charset.StandardCharsets.UTF_8, contentType.getCharset());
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

    @Test
    void runsOfflineRecognitionSessionAndKeepsContractStable() throws Exception {
        JsonNode created = post("sessions", "{\"gameId\":\"huoying\"}", 201);
        assertEquals(1, created.path("apiVersion").asInt());
        assertEquals("ACTIVE", created.path("status").asText());
        assertEquals(1, created.path("round").asInt());
        String session = created.path("sessionId").asText();

        String frame = """
                {"round":1,"opponent":{"name":"宇智波鼬","confidence":0.96},
                 "substitutionConfidence":0,"chakra":{"fillRatio":0.75,"confidence":0.91}}
                """;
        JsonNode first = post("sessions/" + session + "/observations", frame, 200);
        assertEquals("LOW_CONFIDENCE", first.path("substitutionDecision").asText());
        assertEquals("INITIALIZED", first.path("chakraDecision").asText());
        JsonNode second = post("sessions/" + session + "/observations", frame.replace("0.75", "0.50"), 200);
        assertEquals("STARTED", second.path("substitutionDecision").asText());
        assertEquals("DECREASED", second.path("chakraDecision").asText());
        assertEquals("宇智波鼬", second.path("snapshot").path("opponentName").asText());
        assertTrue(second.path("snapshot").path("substitution").path("active").asBoolean());

        JsonNode corrected = post("sessions/" + session + "/correction", "{\"remainingMs\":3000}", 200);
        assertTrue(corrected.path("substitution").path("remainingMs").asLong() <= 3000);
        JsonNode next = post("sessions/" + session + "/rounds/next", "", 200);
        assertEquals(2, next.path("round").asInt());
        assertEquals("", next.path("opponentName").asText());
        assertFalse(next.path("substitution").path("active").asBoolean());
        assertFalse(next.path("chakra").path("initialized").asBoolean());

        JsonNode beforeClose = post("sessions/" + session + "/correction", "{\"remainingMs\":3000}", 200);
        assertEquals(204, delete("sessions/" + session));
        JsonNode closed = get("sessions/" + session, 200);
        assertEquals("CLOSED", closed.path("status").asText());
        assertFalse(closed.path("substitution").path("active").asBoolean());
        assertTrue(closed.path("substitution").path("remainingMs").asLong() > 0);
        assertEquals(closed.toString(), get("sessions/" + session, 200).toString());
        assertEquals(204, delete("sessions/" + session));
        JsonNode closedError = post("sessions/" + session + "/rounds/next", "", 409);
        assertEquals("SESSION_CLOSED", closedError.path("error").path("code").asText());
    }

    @Test
    void onlyOneSlotDropStartsTimerRegardlessOfVisualConfidence() throws Exception {
        String id = post("sessions", "{\"gameId\":\"huoying\"}", 201).path("sessionId").asText();
        String path = "sessions/" + id + "/observations";
        String frame = """
                {"round":1,"opponent":{"name":"","confidence":0},
                 "substitutionConfidence":1,"chakra":{"fillRatio":0.75,"confidence":1}}
                """;
        post(path, frame, 200);
        var visualOnly = post(path, frame, 200);
        assertEquals("LOW_CONFIDENCE", visualOnly.path("substitutionDecision").asText());
        assertFalse(visualOnly.at("/snapshot/substitution/active").asBoolean());
        var partial = post(path, frame.replace("0.75", "0.60"), 200);
        assertFalse(partial.at("/snapshot/substitution/active").asBoolean());
        var multiple = post(path, frame.replace("0.75", "0.00"), 200);
        assertFalse(multiple.at("/snapshot/substitution/active").asBoolean());
        String quiet = frame.replace("Confidence\":1", "Confidence\":0");
        post(path, quiet, 200);
        var drop = post(path, quiet.replace("0.75", "0.50"), 200);
        assertEquals("DECREASED", drop.path("chakraDecision").asText());
        assertTrue(drop.at("/snapshot/substitution/active").asBoolean());
        assertEquals(204, delete("sessions/" + id));
    }

    @Test
    void rejectsBadFramesAndOldRoundsWithStructuredErrors() throws Exception {
        JsonNode created = post("sessions", "{\"gameId\":\"huoying\"}", 201);
        String session = created.path("sessionId").asText();
        JsonNode invalid = post("sessions/" + session + "/observations",
                "{\"round\":1,\"opponent\":{\"name\":\"A\",\"confidence\":2},\"substitutionConfidence\":0.9,\"chakra\":null}", 400);
        assertEquals("INVALID_REQUEST", invalid.path("error").path("code").asText());
        JsonNode missing = post("sessions/" + session + "/observations",
                "{\"round\":1,\"opponent\":{\"name\":\"A\"},\"chakra\":null}", 400);
        assertEquals("INVALID_REQUEST", missing.path("error").path("code").asText());
        JsonNode missingChakra = post("sessions/" + session + "/observations",
                "{\"round\":1,\"opponent\":{\"name\":\"A\",\"confidence\":0.9},\"substitutionConfidence\":0.9}", 400);
        assertEquals("INVALID_REQUEST", missingChakra.path("error").path("code").asText());
        JsonNode unknown = post("sessions/" + session + "/correction",
                "{\"remainingMs\":1000,\"unexpected\":true}", 400);
        assertEquals("INVALID_REQUEST", unknown.path("error").path("code").asText());
        JsonNode fractional = post("sessions/" + session + "/correction",
                "{\"remainingMs\":3000.5}", 400);
        assertEquals("INVALID_REQUEST", fractional.path("error").path("code").asText());
        JsonNode nonEmptyNext = post("sessions/" + session + "/rounds/next", "{}", 400);
        assertEquals("INVALID_REQUEST", nonEmptyNext.path("error").path("code").asText());
        JsonNode whitespaceNext = post("sessions/" + session + "/rounds/next", " ", 400);
        assertEquals("INVALID_REQUEST", whitespaceNext.path("error").path("code").asText());
        JsonNode old = post("sessions/" + session + "/observations",
                "{\"round\":2,\"opponent\":{\"name\":\"A\",\"confidence\":0.9},\"substitutionConfidence\":0.9,\"chakra\":null}", 409);
        assertEquals("ROUND_MISMATCH", old.path("error").path("code").asText());

        JsonNode route = mapper.readTree(raw("GET", "missing-route", null, null).body());
        assertEquals("ROUTE_NOT_FOUND", route.path("error").path("code").asText());
        JsonNode method = mapper.readTree(raw("POST", "health", "{}", "application/json").body());
        assertEquals("METHOD_NOT_ALLOWED", method.path("error").path("code").asText());
        JsonNode media = mapper.readTree(raw("POST", "sessions", "{\"gameId\":\"huoying\"}", "text/plain").body());
        assertEquals("UNSUPPORTED_MEDIA_TYPE", media.path("error").path("code").asText());
    }
}
