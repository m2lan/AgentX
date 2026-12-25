package com.agentx.platform.server.audit;

import java.net.URI;
import java.time.Duration;
import java.util.Locale;
import java.util.Objects;

/**
 * Validated admin configuration for delivering audit metadata to a SIEM
 * webhook. The bearer token is never included in {@code toString}.
 */
public record AuditSiemSettings(
    URI url,
    String bearerToken,
    Duration requestTimeout,
    int maxRows
) {

    public AuditSiemSettings {
        Objects.requireNonNull(url, "url");
        String scheme = url.getScheme() == null
            ? ""
            : url.getScheme().toLowerCase(Locale.ROOT);
        if ((!scheme.equals("http") && !scheme.equals("https"))
            || url.getHost() == null
            || url.getRawUserInfo() != null
            || url.getRawQuery() != null
            || url.getRawFragment() != null) {
            throw new IllegalArgumentException(
                "agentx.audit.siem.url must be an absolute http(s) URI "
                    + "without userinfo, query or fragment");
        }
        if (requestTimeout == null
            || requestTimeout.toMillis() < 100
            || requestTimeout.toMillis() > 60_000) {
            throw new IllegalArgumentException(
                "agentx.audit.siem.request-timeout-ms must be between 100 and 60000");
        }
        if (maxRows < 1 || maxRows > 5000) {
            throw new IllegalArgumentException(
                "agentx.audit.siem.max-rows must be between 1 and 5000");
        }
        if (bearerToken != null && (bearerToken.isBlank() || bearerToken.length() > 4096)) {
            throw new IllegalArgumentException(
                "agentx.audit.siem.bearer-token must be a non-blank value up to 4096 characters");
        }
    }

    @Override
    public String toString() {
        return "AuditSiemSettings[url=" + url + ", maxRows=" + maxRows + "]";
    }
}
