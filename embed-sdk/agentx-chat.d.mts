export const AGENTX_CHAT_TAG: 'agentx-chat';

export class AgentXChatElement extends HTMLElement {
  static readonly observedAttributes: readonly string[];
  newSession(): void;
  cancel(): Promise<void>;
  sendMessage(text?: string): Promise<void>;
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
