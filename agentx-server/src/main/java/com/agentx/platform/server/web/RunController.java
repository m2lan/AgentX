package com.agentx.platform.server.web;

import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.core.run.AgentRun;
import com.agentx.platform.core.run.RunService;
import com.agentx.platform.core.run.RunEventPage;
import com.agentx.platform.core.run.RunStartResult;
import com.agentx.platform.core.run.RunPage;
import com.agentx.platform.protocol.RunEvent;
import com.agentx.platform.protocol.RunView;
import com.agentx.platform.protocol.StartRunRequest;
import com.agentx.platform.server.security.RequestAuthentication;
import com.agentx.platform.server.stream.RunEventStreamService;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.List;

@RestController
@RequestMapping("/v1")
public class RunController {

    public static final String NEXT_CURSOR_HEADER = "X-AgentX-Run-Next-Cursor";
    public static final String NEXT_EVENT_AFTER_HEADER = "X-AgentX-Run-Event-Next-After";

    private final RequestAuthentication authentication;
    private final RunService runs;
    private final RunEventStreamService streams;

    public RunController(
        RequestAuthentication authentication,
        RunService runs,
        RunEventStreamService streams
    ) {
        this.authentication = authentication;
        this.runs = runs;
        this.streams = streams;
    }

    @PostMapping("/sessions/{sessionId}/runs")
    public ResponseEntity<RunView> start(
        @RequestHeader(name = "Authorization", required = false) String authorization,
        @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
        @PathVariable String sessionId,
        @RequestBody StartRunRequest request
    ) {
        Principal principal = authentication.requirePrincipal(authorization);
        RunStartResult result = runs.start(principal, sessionId, request.message(), idempotencyKey);
        HttpStatus status = result.created() ? HttpStatus.ACCEPTED : HttpStatus.OK;
        return ResponseEntity.status(status).body(
            ApiViews.run(result.run(), runs.citations(result.run().runId())));
    }

    @GetMapping("/runs/{runId}")
    public RunView get(
        @RequestHeader(name = "Authorization", required = false) String authorization,
        @PathVariable String runId
    ) {
        Principal principal = authentication.requirePrincipal(authorization);
        AgentRun run = runs.requireOwned(principal, runId);
        return ApiViews.run(run, runs.citations(run.runId()));
    }

    @GetMapping("/runs")
    public ResponseEntity<List<RunView>> listOwned(
        @RequestHeader(name = "Authorization", required = false) String authorization,
        @RequestParam(name = "limit", required = false) Integer limit,
        @RequestParam(name = "cursor", required = false) String cursor,
        @RequestParam(name = "status", required = false) String status,
        @RequestParam(name = "createdAfter", required = false) String createdAfter,
        @RequestParam(name = "createdBefore", required = false) String createdBefore
    ) {
        Principal principal = authentication.requirePrincipal(authorization);
        RunPage page = runs.listOwnedRuns(
            principal, limit, cursor, status,
            createdAfter == null ? null : parseInstant(createdAfter, "createdAfter"),
            createdBefore == null ? null : parseInstant(createdBefore, "createdBefore"));
        ResponseEntity.BodyBuilder response = ResponseEntity.ok();
        if (page.nextCursor() != null) {
            response.header(NEXT_CURSOR_HEADER, page.nextCursor());
        }
        return response.body(page.items().stream()
            .map(run -> ApiViews.run(run, runs.citations(run.runId())))
            .toList());
    }

    @GetMapping("/sessions/{sessionId}/runs")
    public ResponseEntity<List<RunView>> list(
        @RequestHeader(name = "Authorization", required = false) String authorization,
        @PathVariable String sessionId,
        @RequestParam(name = "limit", required = false) Integer limit,
        @RequestParam(name = "cursor", required = false) String cursor,
        @RequestParam(name = "status", required = false) String status,
        @RequestParam(name = "createdAfter", required = false) String createdAfter,
        @RequestParam(name = "createdBefore", required = false) String createdBefore
    ) {
        Principal principal = authentication.requirePrincipal(authorization);
        RunPage page = runs.listRuns(
            principal, sessionId, limit, cursor, status,
            createdAfter == null ? null : parseInstant(createdAfter, "createdAfter"),
            createdBefore == null ? null : parseInstant(createdBefore, "createdBefore"));
        ResponseEntity.BodyBuilder response = ResponseEntity.ok();
        if (page.nextCursor() != null) {
            response.header(NEXT_CURSOR_HEADER, page.nextCursor());
        }
        return response.body(page.items().stream()
            .map(run -> ApiViews.run(run, runs.citations(run.runId())))
            .toList());
    }

    private static Instant parseInstant(String value, String field) {
        try {
            return OffsetDateTime.parse(value).toInstant();
        } catch (DateTimeParseException exception) {
            throw PlatformException.invalid(
                field + " must be an ISO-8601 timestamp with offset");
        }
    }

    @GetMapping("/runs/{runId}/events")
    public ResponseEntity<List<RunEvent>> events(
        @RequestHeader(name = "Authorization", required = false) String authorization,
        @PathVariable String runId,
        @RequestParam(name = "after", required = false) Long after,
        @RequestParam(name = "type", required = false) String type,
        @RequestParam(name = "limit", required = false) Integer limit
    ) {
        Principal principal = authentication.requirePrincipal(authorization);
        if (after == null && type == null && limit == null) {
            return ResponseEntity.ok(runs.events(principal, runId));
        }
        RunEventPage page = runs.eventsAfterPage(
            principal, runId, after == null ? 0L : after, type, limit);
        ResponseEntity.BodyBuilder response = ResponseEntity.ok();
        if (page.nextAfter() != null) {
            response.header(NEXT_EVENT_AFTER_HEADER, String.valueOf(page.nextAfter()));
        }
        return response.body(page.items());
    }

    @GetMapping(path = "/runs/{runId}/events/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(
        @RequestHeader(name = "Authorization", required = false) String authorization,
        @RequestHeader(name = "Last-Event-ID", required = false) String lastEventId,
        @RequestParam(name = "after", required = false) Long after,
        @RequestParam(name = "type", required = false) String type,
        @PathVariable String runId
    ) {
        Principal principal = authentication.requirePrincipal(authorization);
        return streams.open(principal, runId, initialCursor(after, lastEventId), type);
    }

    @PostMapping("/runs/{runId}/cancel")
    public RunView cancel(
        @RequestHeader(name = "Authorization", required = false) String authorization,
        @PathVariable String runId
    ) {
        Principal principal = authentication.requirePrincipal(authorization);
        AgentRun run = runs.cancel(principal, runId);
        return ApiViews.run(run, runs.citations(run.runId()));
    }

    private static long initialCursor(Long after, String lastEventId) {
        if (after != null) {
            if (after < 0) {
                throw PlatformException.invalid("after must not be negative");
            }
            return after;
        }
        if (lastEventId == null || lastEventId.isBlank()) {
            return 0;
        }
        try {
            long cursor = Long.parseLong(lastEventId);
            if (cursor < 0) {
                throw PlatformException.invalid("Last-Event-ID must not be negative");
            }
            return cursor;
        } catch (NumberFormatException e) {
            throw PlatformException.invalid("Last-Event-ID must be an integer");
        }
    }
}
