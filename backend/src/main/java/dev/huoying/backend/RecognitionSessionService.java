package dev.huoying.backend;

import dev.huoying.game.HuoyingGame;
import dev.huoying.recognition.ChakraObservation;
import dev.huoying.recognition.ChakraTracker;
import dev.huoying.recognition.FrameObservation;
import dev.huoying.recognition.OfflineRecognitionProfile;
import dev.huoying.recognition.RecognitionCoordinator;
import dev.huoying.timer.CooldownTimer;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Service
class RecognitionSessionService {
    static final int API_VERSION = 1;

    record OpponentRequest(String name, Double confidence) {}
    record ChakraRequest(Double fillRatio, Double confidence) {}
    record FrameRequest(Long round, OpponentRequest opponent, Double substitutionConfidence,
                        ChakraRequest chakra) {}
    record CorrectionRequest(Long remainingMs) {}

    record GameSummary(String id, String name, java.util.List<AbilitySummary> abilities) {}
    record AbilitySummary(String id, long durationMs) {}
    record GameListResponse(int apiVersion, java.util.List<GameSummary> items) {}

    record SubstitutionSnapshot(long remainingMs, boolean active) {}
    record ChakraSnapshot(Double fillRatio, double lastDecrease, boolean initialized) {}
    record SessionSnapshot(int apiVersion, String sessionId, String gameId, SessionStatus status,
                           long round, String opponentName, SubstitutionSnapshot substitution,
                           ChakraSnapshot chakra) {}
    record FrameResponse(int apiVersion, SessionSnapshot snapshot,
                         CooldownTimer.Decision substitutionDecision,
                         ChakraTracker.Decision chakraDecision) {}

    enum SessionStatus { ACTIVE, CLOSED }

    private static final class Session {
        private final UUID id;
        private final String gameId;
        private final CooldownTimer timer;
        private final RecognitionCoordinator recognition;
        private final Instant createdAt;
        private SessionStatus status = SessionStatus.ACTIVE;
        private SessionSnapshot frozenSnapshot;

        private Session(UUID id, String gameId, CooldownTimer timer,
                        RecognitionCoordinator recognition) {
            this.id = id;
            this.gameId = gameId;
            this.timer = timer;
            this.recognition = recognition;
            this.createdAt = Instant.now();
        }
    }

    private final GameCatalog catalog;
    private final ConcurrentHashMap<UUID, Session> sessions = new ConcurrentHashMap<>();

    RecognitionSessionService(GameCatalog catalog) {
        this.catalog = catalog;
    }

    GameListResponse games() {
        var items = catalog.games().stream()
                .map(game -> new GameSummary(game.id(), game.name(), game.rules().stream()
                        .map(rule -> new AbilitySummary(rule.abilityId(), rule.durationMs())).toList()))
                .toList();
        return new GameListResponse(API_VERSION, items);
    }

    SessionSnapshot create(String gameId) {
        if (gameId == null || gameId.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "gameId is required");
        }
        var game = catalog.games().stream().filter(item -> item.id().equals(gameId)).findFirst()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "GAME_NOT_FOUND", "Unknown game"));
        var rule = game.rules().stream().filter(item -> item.abilityId().equals(HuoyingGame.ABILITY_ID))
                .findFirst().orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "GAME_NOT_FOUND", "Game has no substitution rule"));
        var timer = new CooldownTimer(rule);
        UUID id = UUID.randomUUID();
        var session = new Session(id, gameId, timer,
                RecognitionCoordinator.fused(timer, OfflineRecognitionProfile.initial()));
        sessions.put(id, session);
        return snapshot(session);
    }

    SessionSnapshot get(UUID id) {
        Session session = require(id);
        synchronized (session) {
            return snapshot(session);
        }
    }

    FrameResponse observe(UUID id, FrameRequest request) {
        Session session = require(id);
        validateFrame(request);
        synchronized (session) {
            ensureWritable(session);
            long currentRound = session.timer.snapshot().round();
            if (request.round() != currentRound) {
                throw new ApiException(HttpStatus.CONFLICT, "ROUND_MISMATCH", "Frame belongs to another round",
                        Map.of("currentRound", currentRound));
            }
            long capturedAt = session.timer.nowMs();
            var frame = new FrameObservation(request.round(), capturedAt,
                    request.opponent().name(), request.opponent().confidence(), request.substitutionConfidence());
            var chakra = request.chakra();
            var reading = chakra == null ? null : new ChakraObservation(
                    request.round(), capturedAt, chakra.fillRatio(), chakra.confidence());
            var outcome = session.recognition.accept(frame, reading);
            return new FrameResponse(API_VERSION, snapshot(session),
                    outcome.substitutionDecision(), outcome.chakraDecision());
        }
    }

    SessionSnapshot nextRound(UUID id) {
        Session session = require(id);
        synchronized (session) {
            ensureWritable(session);
            session.recognition.nextRound();
            return snapshot(session);
        }
    }

    SessionSnapshot correct(UUID id, CorrectionRequest request) {
        Session session = require(id);
        if (request == null) throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "Request body is required");
        synchronized (session) {
            ensureWritable(session);
            long duration = catalog.games().stream().filter(game -> game.id().equals(session.gameId))
                    .flatMap(game -> game.rules().stream()).filter(rule -> rule.abilityId().equals(HuoyingGame.ABILITY_ID))
                    .findFirst().orElseThrow().durationMs();
            if (request.remainingMs() == null || request.remainingMs() < 0 || request.remainingMs() > duration) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "remainingMs is outside the cooldown interval",
                        Map.of("field", "remainingMs", "maxRemainingMs", duration));
            }
            session.recognition.correct(request.remainingMs());
            return snapshot(session);
        }
    }

    void close(UUID id) {
        Session session = require(id);
        synchronized (session) {
            if (session.status == SessionStatus.CLOSED) return;
            var timer = session.timer.snapshot();
            var chakra = session.recognition.chakraSnapshot();
            session.status = SessionStatus.CLOSED;
            session.frozenSnapshot = new SessionSnapshot(API_VERSION, session.id.toString(), session.gameId,
                    SessionStatus.CLOSED, timer.round(), timer.opponent(),
                    new SubstitutionSnapshot(timer.remainingMs(), false),
                    new ChakraSnapshot(chakra.initialized() ? chakra.fillRatio() : null,
                            chakra.decrease(), chakra.initialized()));
        }
    }

    private Session require(UUID id) {
        if (id == null) throw new ApiException(HttpStatus.NOT_FOUND, "SESSION_NOT_FOUND", "Session was not found");
        Session session = sessions.get(id);
        if (session == null) throw new ApiException(HttpStatus.NOT_FOUND, "SESSION_NOT_FOUND", "Session was not found");
        return session;
    }

    private static void ensureWritable(Session session) {
        if (session.status == SessionStatus.CLOSED) {
            throw new ApiException(HttpStatus.CONFLICT, "SESSION_CLOSED", "Session is closed");
        }
    }

    private static void validateFrame(FrameRequest request) {
        if (request == null || request.round() == null || request.opponent() == null
                || request.substitutionConfidence() == null || request.opponent().confidence() == null) {
            throw invalidField("round or opponent fields are missing", "round");
        }
        validateConfidence(request.opponent().confidence(), "opponent.confidence");
        validateConfidence(request.substitutionConfidence(), "substitutionConfidence");
        if (request.round() < 1) {
            throw invalidField("round must be at least 1", "round");
        }
        if (request.opponent().name() == null) {
            throw invalidField("opponent.name is required", "opponent.name");
        }
        if (request.chakra() != null) {
            if (request.chakra().fillRatio() == null || request.chakra().confidence() == null) {
                throw invalidField("chakra fields are missing", "chakra.fillRatio");
            }
            validateConfidence(request.chakra().fillRatio(), "chakra.fillRatio");
            validateConfidence(request.chakra().confidence(), "chakra.confidence");
        }
    }

    private static void validateConfidence(double value, String field) {
        if (!Double.isFinite(value) || value < 0 || value > 1) {
            throw invalidField(field + " must be in [0, 1]", field);
        }
    }

    private static ApiException invalidField(String message, String field) {
        return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", message, Map.of("field", field));
    }

    private static SessionSnapshot snapshot(Session session) {
        if (session.frozenSnapshot != null) return session.frozenSnapshot;
        var timer = session.timer.snapshot();
        var chakra = session.recognition.chakraSnapshot();
        return new SessionSnapshot(API_VERSION, session.id.toString(), session.gameId, session.status,
                timer.round(), timer.opponent(), new SubstitutionSnapshot(timer.remainingMs(), timer.active()),
                new ChakraSnapshot(chakra.initialized() ? chakra.fillRatio() : null,
                        chakra.decrease(), chakra.initialized()));
    }
}
