export type AgentXFrameTheme = 'light' | 'dark' | 'auto';

export class AgentXFrameConfigError extends Error {
  constructor(message: string);
}

export interface AgentXFrameConfig {
  baseUrl: string;
  token: string;
  sessionId?: string;
  theme?: AgentXFrameTheme;
}

export function parseFrameConfig(hash: string): AgentXFrameConfig;
