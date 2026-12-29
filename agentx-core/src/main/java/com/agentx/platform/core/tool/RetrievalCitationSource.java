package com.agentx.platform.core.tool;

import com.agentx.platform.core.runtime.RetrievalCitation;

import java.util.List;

/**
 * Optional adapter contract for a read-only retrieval tool. The runtime calls
 * it immediately after a successful invocation to obtain bounded citations.
 * Implementations return {@code null} when the call was not a completed
 * retrieval, and an empty list for a completed search with no hits.
 */
public interface RetrievalCitationSource {

    List<RetrievalCitation> drainCitations(String toolCallId);
}
