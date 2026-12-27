package dev.huoying.backend;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
class RecognitionSessionController {
    private final RecognitionSessionService service;
    private final ObjectMapper mapper;

    RecognitionSessionController(RecognitionSessionService service, ObjectMapper mapper) {
        this.service = service;
        this.mapper = mapper;
    }

    @GetMapping("/games")
    RecognitionSessionService.GameListResponse games() {
        return service.games();
    }

    @PostMapping("/sessions")
    ResponseEntity<RecognitionSessionService.SessionSnapshot> create(@RequestBody CreateSessionRequest request) {
        if (request == null) throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "Request body is required");
        return ResponseEntity.status(HttpStatus.CREATED).body(service.create(request.gameId()));
    }

    @GetMapping("/sessions/{sessionId}")
    RecognitionSessionService.SessionSnapshot get(@PathVariable String sessionId) {
        return service.get(parseId(sessionId));
    }

    @PostMapping("/sessions/{sessionId}/observations")
    RecognitionSessionService.FrameResponse observe(@PathVariable String sessionId,
            @RequestBody JsonNode body) {
        if (body == null || !body.isObject() || !body.has("chakra")) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "chakra is required",
                    java.util.Map.of("field", "chakra"));
        }
        RecognitionSessionService.FrameRequest request;
        try {
            request = mapper.treeToValue(body, RecognitionSessionService.FrameRequest.class);
        } catch (JsonProcessingException error) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "Request body is invalid");
        }
        return service.observe(parseId(sessionId), request);
    }

    @PostMapping("/sessions/{sessionId}/rounds/next")
    RecognitionSessionService.SessionSnapshot nextRound(@PathVariable String sessionId,
            @RequestBody(required = false) String body) {
        if (body != null && !body.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "Request body must be empty");
        }
        return service.nextRound(parseId(sessionId));
    }

    @PostMapping("/sessions/{sessionId}/correction")
    RecognitionSessionService.SessionSnapshot correct(@PathVariable String sessionId,
            @RequestBody RecognitionSessionService.CorrectionRequest request) {
        return service.correct(parseId(sessionId), request);
    }

    @DeleteMapping("/sessions/{sessionId}")
    ResponseEntity<Void> close(@PathVariable String sessionId) {
        service.close(parseId(sessionId));
        return ResponseEntity.noContent().build();
    }

    private static UUID parseId(String value) {
        try {
            return UUID.fromString(value);
        } catch (RuntimeException error) {
            throw new ApiException(HttpStatus.NOT_FOUND, "SESSION_NOT_FOUND", "Session was not found");
        }
    }

    record CreateSessionRequest(String gameId) {}
}
