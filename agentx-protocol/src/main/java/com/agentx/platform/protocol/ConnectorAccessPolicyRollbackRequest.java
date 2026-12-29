package com.agentx.platform.protocol;

/**
 * Roll back by appending a new immutable version copied from an older one.
 * The caller must have observed the currently published version.
 */
public record ConnectorAccessPolicyRollbackRequest(Long expectedPublishedVersion) {
}
