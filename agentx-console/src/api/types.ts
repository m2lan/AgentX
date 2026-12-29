export interface AdminSession {
  username: string;
  tenantId: string;
  workspaceId: string;
  csrfToken: string;
  expiresAt: string;
  approvalEntryAvailable: boolean;
  roles?: string[];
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
  knowledgeBaseIds?: string[];
  knowledgeTopK?: number;
  knowledgeMinScore?: number;
  knowledgeMaxContextChars?: number;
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
  knowledgeBaseIds?: string[];
  knowledgeTopK?: number;
  knowledgeMinScore?: number;
  knowledgeMaxContextChars?: number;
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
  status?: string;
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
  status?: string;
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

export interface ModelOptionView {
  ref: string;
  displayName: string;
  description: string;
}

export interface WorkspaceView {
  username: string;
  tenantId: string;
  workspaceId: string;
  modelOptions: string[];
  modelDetails?: ModelOptionView[];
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
  knowledgeBaseIds?: string[];
  knowledgeTopK?: number;
  knowledgeMinScore?: number;
  knowledgeMaxContextChars?: number;
}

export interface CreateAgentPayload extends AgentDraftPayload {
  agentId: string;
}

export interface UpdateAgentDraftPayload extends AgentDraftPayload {
  revision: number;
}

export interface WriteExecution {
  executionId: string;
  approvalId: string;
  runId: string;
  toolCallId: string;
  toolName: string;
  status: string;
  idempotencyKey: string;
  receiptDigest: string | null;
  failureClass: string | null;
  attemptCount: number;
  createdAt: string;
  updatedAt: string;
  finishedAt: string | null;
  resolvedBy: string | null;
  resolvedAt: string | null;
  resolutionNote: string | null;
}

export interface WriteExecutionPage {
  items: WriteExecution[];
  nextCursor: string | null;
}

export interface WriteExecutionFilters {
  status?: string;
  toolName?: string;
  limit?: number;
  cursor?: string;
}

export interface ConsoleAuditEntry {
  auditId: string;
  username: string;
  tenantId: string;
  workspaceId: string;
  roles: string[];
  action: string;
  targetType: string;
  targetId: string;
  result: string;
  occurredAt: string;
}

export interface ConsoleAuditPage {
  items: ConsoleAuditEntry[];
  nextCursor: string | null;
}

export interface ConnectorPolicyRule {
  tool: string | null;
  access: 'any' | 'read' | 'write';
  effect: 'allow' | 'deny';
  tenants: string[];
  workspaces: string[];
  agents: string[];
  users: string[];
  roles: string[];
}

export interface ConnectorPolicy {
  defaultEffect: 'allow' | 'deny';
  rules: ConnectorPolicyRule[];
}

export interface ConnectorPolicyState {
  tenantId: string;
  workspaceId: string;
  draft: ConnectorPolicy;
  revision: number;
  latestVersion: number;
  publishedVersion: number | null;
  unpublishedChanges: boolean;
  updatedAt: string;
  updatedBy: string;
}

export interface ConnectorPolicyVersion {
  version: number;
  sourceRevision: number;
  policy: ConnectorPolicy;
  publishedAt: string;
  publishedBy: string;
}

export interface ConnectorPolicyView {
  state: ConnectorPolicyState | null;
  published: ConnectorPolicyVersion | null;
  versions: ConnectorPolicyVersion[];
}

export interface ConnectorPolicySimulationRequest {
  candidate?: ConnectorPolicy;
  version?: number;
  toolName: string;
  access: 'read' | 'write';
  agentId: string;
  externalUserId: string;
  roles: string[];
}

export interface KnowledgeBase {
  kbId: string;
  name: string;
  description: string;
  status: string;
  maxParentChars: number;
  maxChildChars: number;
  overlapChars: number;
  allowedRoles: string[];
  embeddingModel: string;
  revision: number;
  createdAt: string;
  createdBy: string;
  updatedAt: string;
  updatedBy: string;
}

export interface KnowledgeBasePage {
  items: KnowledgeBase[];
  nextCursor: string | null;
}

export interface KnowledgeBasePayload {
  name: string;
  description: string;
  maxParentChars: number;
  maxChildChars: number;
  overlapChars: number;
  allowedRoles: string[];
  expectedRevision?: number;
}

export interface KnowledgeDocument {
  documentId: string;
  kbId: string;
  filename: string;
  mimeType: string;
  sizeBytes: number;
  contentSha256: string;
  status: string;
  errorCode: string | null;
  attemptCount: number;
  createdAt: string;
  updatedAt: string;
  indexedAt: string | null;
}

export interface KnowledgeDocumentPage {
  items: KnowledgeDocument[];
  nextCursor: string | null;
}

export interface KnowledgeChunk {
  chunkId: string;
  documentId: string;
  parentChunkId: string | null;
  chunkIndex: number;
  headingPath: string;
  locator: string;
  content: string;
  tokenEstimate: number;
  enabled: boolean;
  contentSha256: string;
  createdAt: string;
  updatedAt: string;
}

export interface KnowledgeChunkPage {
  items: KnowledgeChunk[];
  nextCursor: string | null;
}

export interface KnowledgeSearchHit {
  documentId: string;
  documentName: string;
  chunkId: string;
  parentChunkId: string | null;
  headingPath: string;
  locator: string;
  bm25Score: number;
  vectorScore: number;
  rrfScore: number;
  rerankScore: number | null;
  excerpt: string;
  context: string;
}

export interface KnowledgeSearchTestResult {
  hits: KnowledgeSearchHit[];
  contextChars: number;
}

export interface OperationsWorkerView {
  configuredConcurrency: number;
  leasedRuns: number;
  expiredLeases: number;
  queuedRuns: number;
}

export interface OperationsSiemCursor {
  cursorPresent: boolean;
  leaseActive: boolean;
  leaseUntil: string | null;
  updatedAt: string | null;
}

export interface OperationsDeliveryStatus {
  channel: string;
  systemScoped: boolean;
  lastStatus: string;
  lastAttemptAt: string;
  lastSuccessAt: string | null;
  consecutiveFailures: number;
  lastErrorCode: string | null;
}

export interface OperationsAlertRule {
  name: string;
  value: number;
  threshold: number;
}

export interface OperationsCostLine {
  modelName: string;
  currency: string;
  events: number;
  inputTokens: number;
  outputTokens: number;
  inputCost: number;
  outputCost: number;
  totalCost: number;
}

export interface OperationsOverview {
  tenantId: string;
  workspaceId: string;
  database: { reachable: boolean; checkedAt: string };
  runsByStatus: Record<string, number>;
  workers: OperationsWorkerView;
  approvalsByStatus: Record<string, number>;
  knowledgeDocumentsByStatus: Record<string, number>;
  alerts: { generatedAt: string; alerts: OperationsAlertRule[] };
  siemCursor: OperationsSiemCursor;
  deliveries: OperationsDeliveryStatus[];
  cost: {
    from: string;
    to: string;
    events: number;
    models: OperationsCostLine[];
    totalByCurrency: Record<string, number>;
  };
}

export interface ConsoleAuthConfig {
  localEnabled: boolean;
  oidcEnabled: boolean;
  oidcDisplayName: string | null;
}
