import {
  AgentXEmbedClient,
  AgentXEmbedError,
  type ApprovalDecisionInput,
  type PendingApprovalPage,
  type RunView,
  type ToolApprovalView,
} from '../../agentx-embed.mjs';
import { AGENTX_CHAT_TAG, type AgentXChatElement } from '../../agentx-chat.mjs';
import { parseFrameConfig } from '../../agentx-frame-config.mjs';
import {
  AGENTX_FRAME_SANDBOX,
  attachAgentXFrame,
} from '../../agentx-frame-host.mjs';
import { AGENTX_CHAT_STYLES } from '../../agentx-chat.mjs';

const client = new AgentXEmbedClient({ baseUrl: 'http://127.0.0.1:8080', token: 'short-lived' });

async function exercisePublicTypes(): Promise<void> {
  const session = await client.createSession({ title: 'Type check' });
  const run: RunView = await client.startRun(session.sessionId, 'hello');
  await client.cancelRun(run.runId);
  const page: PendingApprovalPage = await client.listPendingApprovals({ limit: 50 });
  const approval: ToolApprovalView | undefined = page.items[0];
  if (approval) {
    const decision: ApprovalDecisionInput = {
      runId: approval.runId,
      approvalId: approval.approvalId,
      decision: 'approve',
      reason: 'synthetic check',
    };
    await client.decideBatch([decision]);
  }
  const error = new AgentXEmbedError('example', { status: 409, code: 'conflict' });
  if (error.status !== 409) throw new Error('unexpected status');

  const config = parseFrameConfig(
    '#base-url=http%3A%2F%2F127.0.0.1%3A8080&token=short-lived&theme=dark',
  );
  if (config.theme !== 'dark') throw new Error('unexpected theme');

  const iframe = document.createElement('iframe');
  const detach = attachAgentXFrame(iframe, {
    baseUrl: 'http://127.0.0.1:8080',
    token: 'short-lived',
    maxHeight: 900,
    sandbox: AGENTX_FRAME_SANDBOX,
  });
  detach();

  const chat = document.createElement(AGENTX_CHAT_TAG) as AgentXChatElement;
  if (!AGENTX_CHAT_STYLES.includes(':host')) throw new Error('missing chat styles');
  await chat.sendMessage('hello', { idempotencyKey: 'key-1' });
  chat.newSession();
}

void exercisePublicTypes;
