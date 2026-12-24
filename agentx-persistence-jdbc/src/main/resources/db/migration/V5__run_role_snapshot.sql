-- Roles are captured from the signed embed token when a run is created.
-- Old runs without a role snapshot keep the empty default.
ALTER TABLE agentx_run ADD COLUMN roles_json TEXT NOT NULL DEFAULT '[]';
