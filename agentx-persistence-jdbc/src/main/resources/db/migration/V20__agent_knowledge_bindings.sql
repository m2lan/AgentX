ALTER TABLE agentx_agent_definition
    ADD COLUMN knowledge_config_json TEXT NOT NULL DEFAULT '{}';

ALTER TABLE agentx_agent_version
    ADD COLUMN knowledge_config_json TEXT NOT NULL DEFAULT '{}';
