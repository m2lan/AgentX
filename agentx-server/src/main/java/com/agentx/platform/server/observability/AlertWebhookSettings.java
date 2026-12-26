package com.agentx.platform.server.observability;

import java.net.URI;
import java.time.Duration;
import java.util.Locale;
import java.util.Objects;

/**
 * Validated admin configuration for manual alert webhook delivery. The bearer
 * token is intentionally omitted from toString.
 */
public record AlertWebhookSettings(
    URI url,
    String bearerToken,
    Duration requestTimeout
) {

    public AlertWebhookSettings {
        Objects.requireNonNull(url, "url");
        String scheme = url.getScheme() == null ? "" : url.getScheme().toLowerCase(Locale.ROOT);
        if ((!scheme.equals("http") && !scheme.equals("https"))
            || url.getHost() == null
            || url.getRawUserInfo() != null
            || url.getRawQuery() != null
            || url.getRawFragment() != null) {
            throw new IllegalArgumentException(
                "agentx.alerts.webhook.url must be an absolute http(s) URI "
                    + "without userinfo, query or fragment");
        }
        if (requestTimeout == null
            || requestTimeout.toMillis() < 100
            || requestTimeout.toMillis() > 60_000) {
            throw new IllegalArgumentException(
                "agentx.alerts.webhook.request-timeout-ms must be between 100 and 60000");
        }
        if (bearerToken != null && (bearerToken.isBlank() || bearerToken.length() > 4096)) {
            throw new IllegalArgumentException(
                "agentx.alerts.webhook.bearer-token must be a non-blank value up to 4096 characters");
        }
    }

    @Override
    public String toString() {
        return "AlertWebhookSettings[url=" + url + "]";
    }
}
