import { request, requestForm } from './http';
import type {
  AdminSession,
  AgentPage,
  AgentVersion,
  AgentVersionList,
  AgentView,
  ConnectorPolicy,
  ConnectorPolicySimulationRequest,
  ConnectorPolicyView,
  ConsoleAuditPage,
  ConsoleAuthConfig,
  ApproverSession,
  CreateAgentPayload,
  EmbedToken,
  ToolCatalog,
  UpdateAgentDraftPayload,
  WriteExecution,
  WriteExecutionFilters,
  WriteExecutionPage,
  WorkspaceView,
  KnowledgeBase,
  KnowledgeBasePage,
  KnowledgeBasePayload,
  KnowledgeDocument,
  KnowledgeDocumentPage,
  KnowledgeChunkPage,
  KnowledgeChunk,
  KnowledgeSearchTestResult,
  OperationsOverview,
} from './types';

const API = '/console/api';

function encode(value: string): string {
  return encodeURIComponent(value);
}

export function getAdminSession(): Promise<AdminSession> {
  return request<AdminSession>('GET', `${API}/auth/session`);
}

export function loginAdmin(
  username: string,
  password: string,
): Promise<AdminSession> {
  return request<AdminSession>('POST', `${API}/auth/login`, { username, password });
}

export function logoutAdmin(csrfToken: string): Promise<void> {
  return request<void>('POST', `${API}/auth/logout`, {}, { csrfToken });
}

export function getApproverSession(): Promise<ApproverSession> {
  return request<ApproverSession>('GET', `${API}/auth/approver/session`);
}

export function loginApprover(
  username: string,
  password: string,
): Promise<ApproverSession> {
  return request<ApproverSession>('POST', `${API}/auth/approver/login`, {
    username,
    password,
  });
}

export function logoutApprover(csrfToken: string): Promise<void> {
  return request<void>('POST', `${API}/auth/approver/logout`, {}, { csrfToken });
}

export function issueApproverToken(csrfToken: string): Promise<EmbedToken> {
  return request<EmbedToken>('POST', `${API}/approvals/token`, {}, { csrfToken });
}

export function getWorkspace(): Promise<WorkspaceView> {
  return request<WorkspaceView>('GET', `${API}/workspace`);
}

export function listAgents(limit = 50, cursor?: string): Promise<AgentPage> {
  const query = new URLSearchParams({ limit: String(limit) });
  if (cursor) query.set('cursor', cursor);
  return request<AgentPage>('GET', `${API}/agents?${query.toString()}`);
}

export function createAgent(
  payload: CreateAgentPayload,
  csrfToken: string,
): Promise<AgentView> {
  return request<AgentView>('POST', `${API}/agents`, payload, { csrfToken });
}

export function getAgent(agentId: string): Promise<AgentView> {
  return request<AgentView>('GET', `${API}/agents/${encode(agentId)}`);
}

export function updateAgentDraft(
  agentId: string,
  payload: UpdateAgentDraftPayload,
  csrfToken: string,
): Promise<AgentView> {
  return request<AgentView>(
    'PUT',
    `${API}/agents/${encode(agentId)}/draft`,
    payload,
    { csrfToken },
  );
}

export function publishAgent(
  agentId: string,
  revision: number,
  csrfToken: string,
): Promise<AgentVersion> {
  return request<AgentVersion>(
    'POST',
    `${API}/agents/${encode(agentId)}/publish`,
    { revision },
    { csrfToken },
  );
}

export function listAgentVersions(agentId: string): Promise<AgentVersionList> {
  return request<AgentVersionList>('GET', `${API}/agents/${encode(agentId)}/versions`);
}

export function restoreAgentVersion(
  agentId: string,
  version: number,
  revision: number,
  csrfToken: string,
): Promise<AgentView> {
  return request<AgentView>(
    'POST',
    `${API}/agents/${encode(agentId)}/versions/${version}/restore-draft`,
    { revision },
    { csrfToken },
  );
}

export function archiveAgent(
  agentId: string,
  csrfToken: string,
): Promise<AgentView> {
  return request<AgentView>(
    'POST',
    `${API}/agents/${encode(agentId)}/archive`,
    {},
    { csrfToken },
  );
}

export function restoreAgent(
  agentId: string,
  csrfToken: string,
): Promise<AgentView> {
  return request<AgentView>(
    'POST',
    `${API}/agents/${encode(agentId)}/restore`,
    {},
    { csrfToken },
  );
}

export function listAgentTools(
  agentId: string,
  query?: string,
): Promise<ToolCatalog> {
  const params = new URLSearchParams();
  if (query) params.set('query', query);
  const suffix = params.toString() ? `?${params.toString()}` : '';
  return request<ToolCatalog>('GET', `${API}/agents/${encode(agentId)}/tools${suffix}`);
}

export function listConnectorCatalog(query?: string): Promise<ToolCatalog> {
  const params = new URLSearchParams();
  if (query) params.set('query', query);
  const suffix = params.toString() ? `?${params.toString()}` : '';
  return request<ToolCatalog>('GET', `${API}/connectors/catalog${suffix}`);
}

export function issueDebugToken(
  agentId: string,
  csrfToken: string,
): Promise<EmbedToken> {
  return request<EmbedToken>(
    'POST',
    `${API}/agents/${encode(agentId)}/debug-token`,
    {},
    { csrfToken },
  );
}

export function listWriteExecutions(
  filters: WriteExecutionFilters = {},
): Promise<WriteExecutionPage> {
  const query = new URLSearchParams();
  if (filters.status) query.set('status', filters.status);
  if (filters.toolName) query.set('toolName', filters.toolName);
  query.set('limit', String(filters.limit ?? 50));
  if (filters.cursor) query.set('cursor', filters.cursor);
  return request<WriteExecutionPage>(
    'GET',
    `${API}/approvals/executions?${query.toString()}`,
  );
}

export function resolveWriteExecution(
  executionId: string,
  outcome: 'succeeded' | 'failed',
  note: string,
  csrfToken: string,
): Promise<WriteExecution> {
  return request<WriteExecution>(
    'POST',
    `${API}/approvals/executions/${encode(executionId)}/resolve`,
    { outcome, note },
    { csrfToken },
  );
}

export function listConsoleAudit(
  limit = 50,
  cursor?: string,
): Promise<ConsoleAuditPage> {
  const query = new URLSearchParams({ limit: String(limit) });
  if (cursor) query.set('cursor', cursor);
  return request<ConsoleAuditPage>(
    'GET',
    `${API}/audit?${query.toString()}`,
  );
}

export function getConnectorPolicy(): Promise<ConnectorPolicyView> {
  return request<ConnectorPolicyView>('GET', `${API}/connector-access-policy`);
}

export function saveConnectorPolicyDraft(
  revision: number,
  policy: ConnectorPolicy,
  csrfToken: string,
): Promise<ConnectorPolicyView> {
  return request<ConnectorPolicyView>(
    'PUT',
    `${API}/connector-access-policy/draft`,
    { revision, defaultEffect: policy.defaultEffect, rules: policy.rules },
    { csrfToken },
  );
}

export function publishConnectorPolicy(
  revision: number,
  csrfToken: string,
): Promise<ConnectorPolicyView> {
  return request<ConnectorPolicyView>(
    'POST',
    `${API}/connector-access-policy/publish`,
    { revision },
    { csrfToken },
  );
}

export function rollbackConnectorPolicy(
  version: number,
  expectedPublishedVersion: number,
  csrfToken: string,
): Promise<ConnectorPolicyView> {
  return request<ConnectorPolicyView>(
    'POST',
    `${API}/connector-access-policy/versions/${version}/rollback`,
    { expectedPublishedVersion },
    { csrfToken },
  );
}

export function simulateConnectorPolicy(
  payload: ConnectorPolicySimulationRequest,
): Promise<{ allowed: boolean }> {
  return request<{ allowed: boolean }>(
    'POST',
    `${API}/connector-access-policy/simulate`,
    payload,
  );
}

export function listKnowledgeBases(
  limit = 50,
  cursor?: string,
): Promise<KnowledgeBasePage> {
  const query = new URLSearchParams({ limit: String(limit) });
  if (cursor) query.set('cursor', cursor);
  return request<KnowledgeBasePage>(
    'GET', `${API}/knowledge-bases?${query.toString()}`);
}

export function getKnowledgeBase(kbId: string): Promise<KnowledgeBase> {
  return request<KnowledgeBase>('GET', `${API}/knowledge-bases/${encode(kbId)}`);
}

export function createKnowledgeBase(
  payload: KnowledgeBasePayload,
  csrf: string,
): Promise<KnowledgeBase> {
  return request<KnowledgeBase>(
    'POST', `${API}/knowledge-bases`, payload, { csrfToken: csrf });
}

export function updateKnowledgeBase(
  kbId: string,
  payload: KnowledgeBasePayload,
  csrf: string,
): Promise<KnowledgeBase> {
  return request<KnowledgeBase>(
    'PUT', `${API}/knowledge-bases/${encode(kbId)}`, payload, { csrfToken: csrf });
}

export function archiveKnowledgeBase(
  kbId: string,
  csrf: string,
): Promise<KnowledgeBase> {
  return request<KnowledgeBase>(
    'POST', `${API}/knowledge-bases/${encode(kbId)}/archive`, {}, { csrfToken: csrf });
}

export function restoreKnowledgeBase(
  kbId: string,
  csrf: string,
): Promise<KnowledgeBase> {
  return request<KnowledgeBase>(
    'POST', `${API}/knowledge-bases/${encode(kbId)}/restore`, {}, { csrfToken: csrf });
}

export function listKnowledgeDocuments(
  kbId: string,
  limit = 50,
  cursor?: string,
): Promise<KnowledgeDocumentPage> {
  const query = new URLSearchParams({ limit: String(limit) });
  if (cursor) query.set('cursor', cursor);
  return request<KnowledgeDocumentPage>(
    'GET', `${API}/knowledge-bases/${encode(kbId)}/documents?${query.toString()}`);
}

export function uploadKnowledgeDocument(
  kbId: string,
  file: File,
  csrf: string,
): Promise<KnowledgeDocument> {
  const form = new FormData();
  form.append('file', file, file.name);
  return requestForm<KnowledgeDocument>(
    `${API}/knowledge-bases/${encode(kbId)}/documents`, form, { csrfToken: csrf });
}

export function retryKnowledgeDocument(
  kbId: string,
  documentId: string,
  csrf: string,
): Promise<KnowledgeDocument> {
  return request<KnowledgeDocument>(
    'POST',
    `${API}/knowledge-bases/${encode(kbId)}/documents/${encode(documentId)}/retry`,
    {},
    { csrfToken: csrf },
  );
}

export function reindexKnowledgeDocument(
  kbId: string,
  documentId: string,
  csrf: string,
): Promise<KnowledgeDocument> {
  return request<KnowledgeDocument>(
    'POST',
    `${API}/knowledge-bases/${encode(kbId)}/documents/${encode(documentId)}/reindex`,
    {},
    { csrfToken: csrf },
  );
}

export function listKnowledgeChunks(
  kbId: string,
  documentId: string,
  options: { enabled?: boolean; limit?: number; cursor?: string } = {},
): Promise<KnowledgeChunkPage> {
  const query = new URLSearchParams({ limit: String(options.limit ?? 50) });
  if (options.enabled !== undefined) query.set('enabled', String(options.enabled));
  if (options.cursor) query.set('cursor', options.cursor);
  return request<KnowledgeChunkPage>(
    'GET',
    `${API}/knowledge-bases/${encode(kbId)}/documents/${encode(documentId)}/chunks?${query.toString()}`,
  );
}

export function updateKnowledgeChunk(
  kbId: string,
  documentId: string,
  chunkId: string,
  payload: { enabled?: boolean; content?: string },
  csrf: string,
): Promise<KnowledgeChunk> {
  return request<KnowledgeChunk>(
    'PUT',
    `${API}/knowledge-bases/${encode(kbId)}/documents/${encode(documentId)}/chunks/${encode(chunkId)}`,
    payload,
    { csrfToken: csrf },
  );
}

export function reindexKnowledgeChunk(
  kbId: string,
  documentId: string,
  chunkId: string,
  csrf: string,
): Promise<KnowledgeChunk> {
  return request<KnowledgeChunk>(
    'POST',
    `${API}/knowledge-bases/${encode(kbId)}/documents/${encode(documentId)}/chunks/${encode(chunkId)}/reindex`,
    {},
    { csrfToken: csrf },
  );
}

export function searchKnowledgeBase(
  kbId: string,
  payload: {
    query: string;
    topK?: number;
    minScore?: number;
    maxContextChars?: number;
    roles?: string[];
  },
  csrf: string,
): Promise<KnowledgeSearchTestResult> {
  return request<KnowledgeSearchTestResult>(
    'POST',
    `${API}/knowledge-bases/${encode(kbId)}/search-test`,
    payload,
    { csrfToken: csrf },
  );
}

export function getOperationsOverview(): Promise<OperationsOverview> {
  return request<OperationsOverview>('GET', `${API}/operations/overview`);
}

export function getAuthConfig(): Promise<ConsoleAuthConfig> {
  return request<ConsoleAuthConfig>('GET', `${API}/auth/config`);
}
