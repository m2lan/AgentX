import type { AgentXFrameTheme } from './agentx-frame-config.mjs';

export { AgentXFrameConfigError } from './agentx-frame-config.mjs';
export const AGENTX_FRAME_SANDBOX: 'allow-scripts allow-same-origin allow-forms';

export interface AttachAgentXFrameOptions {
  baseUrl: string;
  token: string;
  title?: string;
  sessionId?: string;
  theme?: AgentXFrameTheme;
  frameUrl?: string;
  frameOrigin?: string;
  maxHeight?: number;
  sandbox?: string | null;
}

export function attachAgentXFrame(
  iframe: HTMLIFrameElement,
  options: AttachAgentXFrameOptions
): () => void;
