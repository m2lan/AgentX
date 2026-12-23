package com.agentx.platform.server.web;

import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.run.AgentRun;
import com.agentx.platform.core.run.RunService;
import com.agentx.platform.protocol.RunEvent;
import com.agentx.platform.protocol.RunView;
import com.agentx.platform.protocol.StartRunRequest;
import com.agentx.platform.server.security.RequestAuthentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/v1")
public class RunController {

    private final RequestAuthentication authentication;
    private final RunService runs;

    public RunController(RequestAuthentication authentication, RunService runs) {
        this.authentication = authentication;
        this.runs = runs;
    }

    @PostMapping("/sessions/{sessionId}/runs")
    public RunView execute(
        @RequestHeader(name = "Authorization", required = false) String authorization,
        @PathVariable String sessionId,
        @RequestBody StartRunRequest request
    ) {
        Principal principal = authentication.requirePrincipal(authorization);
        AgentRun run = runs.execute(principal, sessionId, request.message());
        return ApiViews.run(run);
    }

    @GetMapping("/runs/{runId}")
    public RunView get(
        @RequestHeader(name = "Authorization", required = false) String authorization,
        @PathVariable String runId
    ) {
        Principal principal = authentication.requirePrincipal(authorization);
        return ApiViews.run(runs.requireOwned(principal, runId));
    }

    @GetMapping("/runs/{runId}/events")
    public List<RunEvent> events(
        @RequestHeader(name = "Authorization", required = false) String authorization,
        @PathVariable String runId
    ) {
        Principal principal = authentication.requirePrincipal(authorization);
        return runs.events(principal, runId);
    }
}
