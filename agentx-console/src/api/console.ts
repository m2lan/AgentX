import { request } from './http';
import type {
  AdminSession,
  AgentPage,
  AgentVersion,
  AgentVersionList,
  AgentView,
  ApproverSession,
  CreateAgentPayload,
  EmbedToken,
  ToolCatalog,
  UpdateAgentDraftPayload,
  WorkspaceView,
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
