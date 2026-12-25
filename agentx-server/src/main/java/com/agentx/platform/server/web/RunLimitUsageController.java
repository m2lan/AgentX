package com.agentx.platform.server.web;

import com.agentx.platform.core.auth.Principal;
import com.agentx.platform.core.quota.RunLimitUsage;
import com.agentx.platform.core.quota.RunQuotaService;
import com.agentx.platform.protocol.RunLimitUsageView;
import com.agentx.platform.server.security.RequestAuthentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Read-only observability for the authenticated caller's current quota
 * windows. The scope is always taken from the verified embed token.
 */
@RestController
@RequestMapping("/v1/limits")
public class RunLimitUsageController {

    private final RequestAuthentication authentication;
    private final RunQuotaService quotas;

    public RunLimitUsageController(
        RequestAuthentication authentication,
        RunQuotaService quotas
    ) {
        this.authentication = authentication;
        this.quotas = quotas;
    }

    @GetMapping("/current")
    public RunLimitUsageView current(
        @RequestHeader(name = "Authorization", required = false) String authorization
    ) {
        Principal actor = authentication.requirePrincipal(authorization);
        RunLimitUsage usage = quotas.currentUsage(actor);
        return new RunLimitUsageView(
            new RunLimitUsageView.WindowLimit(
                usage.runStartLimit(),
                usage.runStartUsed(),
                usage.runStartWindowStart(),
                usage.runStartWindowEnd()
            ),
            new RunLimitUsageView.WindowLimit(
                usage.tokenLimit(),
                usage.tokenUsed(),
                usage.tokenWindowStart(),
                usage.tokenWindowEnd()
            ),
            new RunLimitUsageView.CostLimit(
                usage.costCurrency(),
                usage.costLimit(),
                usage.costUsed(),
                usage.costWindowStart(),
                usage.costWindowEnd()
            )
        );
    }
}
