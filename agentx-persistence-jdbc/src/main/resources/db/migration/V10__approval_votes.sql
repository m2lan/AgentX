CREATE TABLE IF NOT EXISTS agentx_tool_approval_vote (
    approval_id               VARCHAR(80)  NOT NULL,
    approver_external_user_id VARCHAR(128) NOT NULL,
    decided_at                BIGINT       NOT NULL,
    PRIMARY KEY (approval_id, approver_external_user_id),
    CONSTRAINT fk_agentx_tool_approval_vote_approval
        FOREIGN KEY (approval_id) REFERENCES agentx_tool_approval (approval_id) ON DELETE CASCADE
);

INSERT INTO agentx_tool_approval_vote
    (approval_id, approver_external_user_id, decided_at)
SELECT approval_id, decided_by, COALESCE(decided_at, created_at)
FROM agentx_tool_approval
WHERE decided_by IS NOT NULL
  AND status IN ('APPROVED', 'EXECUTED', 'FAILED')
  AND NOT EXISTS (
      SELECT 1 FROM agentx_tool_approval_vote vote
      WHERE vote.approval_id = agentx_tool_approval.approval_id
        AND vote.approver_external_user_id = agentx_tool_approval.decided_by
  );
