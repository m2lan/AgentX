import type { RunEvent, RunView, SessionView } from './agentx-embed.mjs';

export const AGENTX_CHAT_TAG: 'agentx-chat';
export const AGENTX_CHAT_STYLES: string;

export interface AgentXRunStartedDetail {
  runId: string;
  sessionId: string;
}

export interface AgentXChatErrorDetail {
  message: string;
  status: number;
  code: string | null;
}

export interface AgentXChatEventMap {
  'agentx-run-started': CustomEvent<AgentXRunStartedDetail>;
  'agentx-run-complete': CustomEvent<RunView>;
  'agentx-run-terminal': CustomEvent<RunEvent>;
  'agentx-event': CustomEvent<RunEvent>;
  'agentx-approval-requested': CustomEvent<Record<string, unknown>>;
  'agentx-error': CustomEvent<AgentXChatErrorDetail>;
}

export class AgentXChatElement extends HTMLElement {
  static readonly observedAttributes: readonly string[];
  readonly sessionId: string | null;
  readonly runId: string | null;
  readonly isSending: boolean;
  newSession(): void;
  cancel(): Promise<RunView | null>;
  sendMessage(
    text?: string,
    options?: { idempotencyKey?: string }
  ): Promise<RunView | null>;
  renameSession(title: string): Promise<SessionView>;
  addEventListener<K extends keyof AgentXChatEventMap>(
    type: K,
    listener: (this: AgentXChatElement, event: AgentXChatEventMap[K]) => void,
    options?: boolean | AddEventListenerOptions
  ): void;
  addEventListener(
    type: string,
    listener: EventListenerOrEventListenerObject,
    options?: boolean | AddEventListenerOptions
  ): void;
  removeEventListener<K extends keyof AgentXChatEventMap>(
    type: K,
    listener: (this: AgentXChatElement, event: AgentXChatEventMap[K]) => void,
    options?: boolean | EventListenerOptions
  ): void;
  removeEventListener(
    type: string,
    listener: EventListenerOrEventListenerObject,
    options?: boolean | EventListenerOptions
  ): void;
}

export function registerAgentXChat(target?: {
  customElements: CustomElementRegistry;
  HTMLElement: typeof HTMLElement;
}): boolean;

declare global {
  interface HTMLElementTagNameMap {
    'agentx-chat': AgentXChatElement;
  }
}
