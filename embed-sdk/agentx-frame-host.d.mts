import type { AgentXFrameTheme } from './agentx-frame-config.mjs';

export { AgentXFrameConfigError } from './agentx-frame-config.mjs';

export interface AttachAgentXFrameOptions {
  baseUrl: string;
  token: string;
  title?: string;
  sessionId?: string;
  theme?: AgentXFrameTheme;
  frameUrl?: string;
  frameOrigin?: string;
  maxHeight?: number;
}

export function attachAgentXFrame(
  iframe: HTMLIFrameElement,
  options: AttachAgentXFrameOptions
): () => void;
