package com.agentx.platform.core.operations;

/**
 * Fixed, safe delivery error classification. Upstream response bodies,
 * endpoint URLs, credentials and exception messages are never stored.
 */
public enum DeliveryErrorCode {
    HTTP_4XX,
    HTTP_5XX,
    TIMEOUT,
    NETWORK_ERROR,
    REDIRECT_BLOCKED,
    INTERNAL_ERROR
}
