package com.agentx.platform.server.web;

import com.agentx.platform.core.error.PlatformException;
import com.agentx.platform.protocol.ConsoleAuthConfigView;
import com.agentx.platform.server.config.ConsoleProperties;
import com.agentx.platform.server.config.OidcConsoleProperties;
import com.agentx.platform.server.console.ConsoleIdentity;
import com.agentx.platform.server.console.ConsoleSessionService;
import com.agentx.platform.server.console.ConsoleSessionService.AdminSession;
import com.agentx.platform.server.console.OidcConsoleAuthProvider;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.WebUtils;

import java.net.URI;
import java.time.Duration;

/**
 * Public console login configuration plus the OIDC Authorization Code + PKCE
 * login and callback routes. The callback establishes the same persisted V16
 * administrator session and HttpOnly/Strict/Secure cookie as local login.
 */
@RestController
@RequestMapping("/console/api/auth")
public class OidcConsoleAuthController {

    static final String BINDING_COOKIE = "agentx_oidc_binding";

    private final ConsoleSessionService sessions;
    private final ConsoleProperties consoleProperties;
    private final OidcConsoleProperties oidcProperties;
    private final OidcConsoleAuthProvider provider;

    public OidcConsoleAuthController(
        ConsoleSessionService sessions,
        ConsoleProperties consoleProperties,
        OidcConsoleProperties oidcProperties,
        OidcConsoleAuthProvider provider
    ) {
        this.sessions = sessions;
        this.consoleProperties = consoleProperties;
        this.oidcProperties = oidcProperties;
        this.provider = provider;
    }

    @GetMapping("/config")
    public ConsoleAuthConfigView config() {
        boolean consoleEnabled = consoleProperties.isEnabled();
        boolean oidcEnabled = consoleEnabled && oidcProperties.isEnabled();
        return new ConsoleAuthConfigView(
            consoleEnabled && sessions.localAdminLoginEnabled(),
            oidcEnabled,
            oidcEnabled ? oidcProperties.getDisplayName() : null
        );
    }

    @GetMapping("/oidc/login")
    public ResponseEntity<Void> login(HttpServletRequest request) {
        requireConsoleEnabled();
        OidcConsoleAuthProvider.AuthorizationStart start = provider.beginAuthorization();
        return ResponseEntity.status(HttpStatus.FOUND)
            .header(HttpHeaders.SET_COOKIE, ConsoleControllerSupport.oidcBindingCookie(
                BINDING_COOKIE,
                start.browserBinding(),
                Duration.ofSeconds(oidcProperties.getStateTtlSeconds()),
                sessions.cookieSecure(request)).toString())
            .location(start.authorizationUri())
            .cacheControl(CacheControl.noStore())
            .build();
    }

    @GetMapping("/oidc/callback")
    public ResponseEntity<Void> callback(
        @RequestParam(name = "code", required = false) String code,
        @RequestParam(name = "state", required = false) String state,
        @RequestParam(name = "error", required = false) String error,
        HttpServletRequest request,
        HttpServletResponse response
    ) {
        boolean secure = sessions.cookieSecure(request);
        // Every callback outcome clears the one-time browser binding cookie.
        response.addHeader(HttpHeaders.SET_COOKIE,
            ConsoleControllerSupport.oidcBindingCookie(
                BINDING_COOKIE, "", Duration.ZERO, secure).toString());
        requireConsoleEnabled();
        Cookie bindingCookie = WebUtils.getCookie(request, BINDING_COOKIE);
        String browserBinding = bindingCookie == null ? null : bindingCookie.getValue();
        if (error != null) {
            provider.cancelAuthorization(state, browserBinding);
            throw PlatformException.unauthenticated("OIDC login failed");
        }
        ConsoleIdentity identity =
            provider.completeAuthorization(code, state, browserBinding);
        AdminSession session = sessions.loginVerifiedAdmin(identity);
        response.addHeader(HttpHeaders.SET_COOKIE,
            ConsoleControllerSupport.cookie(
                ConsoleSessionService.ADMIN_COOKIE,
                session.id(),
                sessions.adminSessionTtl(),
                secure).toString());
        return ResponseEntity.status(HttpStatus.FOUND)
            .location(URI.create("/console/"))
            .cacheControl(CacheControl.noStore())
            .build();
    }

    private void requireConsoleEnabled() {
        if (!sessions.enabled()) {
            throw PlatformException.notFound("Console is disabled");
        }
    }
}
