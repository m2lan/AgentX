package com.agentx.platform.protocol;

import java.time.Instant;

public record ConnectorAccessPolicyVersionView(
    long version,
    long sourceRevision,
    ConnectorAccessPolicyView policy,
    Instant publishedAt,
    String publishedBy
) {
}
