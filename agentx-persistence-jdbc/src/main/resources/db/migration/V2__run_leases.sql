ALTER TABLE agentx_run ADD COLUMN lease_owner VARCHAR(128);
ALTER TABLE agentx_run ADD COLUMN lease_expires_at BIGINT;
ALTER TABLE agentx_run ADD COLUMN attempts INT NOT NULL DEFAULT 0;

CREATE INDEX IF NOT EXISTS idx_agentx_run_lease
    ON agentx_run (status, lease_expires_at);
