export interface AdminSession {
  username: string;
  tenantId: string;
  workspaceId: string;
  csrfToken: string;
  expiresAt: string;
  approvalEntryAvailable: boolean;
}

export interface ApproverSession {
  username: string;
  tenantId: string;
  workspaceId: string;
  agentId: string;
  externalUserId: string;
  csrfToken: string;
  expiresAt: string;
}

export interface EmbedToken {
  token: string;
  expiresAt: string;
  externalUserId: string;
}

export interface AgentDraft {
  name: string;
  description: string;
  systemPrompt: string;
  modelRef: string;
  tools: string[];
  revision: number;
  updatedAt: string;
  updatedBy: string;
}

export interface AgentVersion {
  version: number;
  sourceRevision: number;
  name: string;
  description: string;
  systemPrompt: string;
  modelRef: string;
  tools: string[];
  publishedAt: string;
  publishedBy: string;
}

export interface AgentView {
  agentId: string;
  draft: AgentDraft;
  published: AgentVersion | null;
  latestVersion: number;
  publishedVersion: number | null;
  unpublishedChanges: boolean;
  createdAt: string;
  createdBy: string;
}

export interface AgentSummary {
  agentId: string;
  name: string;
  description: string;
  revision: number;
  latestVersion: number;
  publishedVersion: number | null;
  unpublishedChanges: boolean;
  createdAt: string;
  updatedAt: string;
  updatedBy: string;
}

export interface AgentPage {
  items: AgentSummary[];
  nextCursor: string | null;
}

export interface AgentVersionList {
  items: AgentVersion[];
}

export interface ToolCatalogItem {
  name: string;
  source: string;
  readOnly: boolean;
  bindable: boolean;
}

export interface ToolCatalog {
  items: ToolCatalogItem[];
}

export interface WorkspaceView {
  username: string;
  tenantId: string;
  workspaceId: string;
  modelOptions: string[];
  connectors: {
    httpEnabled: boolean;
    httpReadOnlyTools: number;
    httpWriteTools: number;
    mcpEnabled: boolean;
    mcpReadOnlyTools: number;
    mcpWriteTools: number;
  };
  health: {
    databaseReachable: boolean;
    checkedAt: string;
  };
  approvalEntryAvailable: boolean;
}

export interface AgentDraftPayload {
  name: string;
  description: string;
  systemPrompt: string;
  modelRef: string;
  tools: string[];
}

export interface CreateAgentPayload extends AgentDraftPayload {
  agentId: string;
}

export interface UpdateAgentDraftPayload extends AgentDraftPayload {
  revision: number;
}
