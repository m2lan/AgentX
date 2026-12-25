import express from 'express';
import { randomUUID } from 'node:crypto';
import { McpServer } from '@modelcontextprotocol/sdk/server/mcp.js';
import { StreamableHTTPServerTransport } from '@modelcontextprotocol/sdk/server/streamableHttp.js';
import { isInitializeRequest } from '@modelcontextprotocol/sdk/types.js';
import { z } from 'zod';

// Independent Streamable HTTP MCP server implemented with the official
// TypeScript SDK. This is a local loopback acceptance peer, not an external
// production MCP server; AgentX's own McpTestServer is deliberately not used.
const app = express();
app.use(express.json({ limit: '1mb' }));
const sessions = new Map();
let writeCalls = 0;

function buildServer() {
  const server = new McpServer({
    name: 'agentx-mcp-sdk-acceptance',
    version: '1.0.0',
  });
  server.registerTool(
    'sdk_echo',
    {
      title: 'SDK echo',
      description: 'Echo text through the official MCP SDK server',
      inputSchema: { text: z.string().describe('text to echo') },
    },
    async ({ text }) => ({
      content: [{ type: 'text', text: `sdk-echo:${text}` }],
    }),
  );
  server.registerTool(
    'sdk_write_note',
    {
      title: 'SDK write note',
      description: 'Store a note in the in-memory acceptance server',
      inputSchema: { note: z.string().describe('note to store') },
    },
    async ({ note }) => {
      writeCalls += 1;
      return { content: [{ type: 'text', text: `stored:${note}` }] };
    },
  );
  return server;
}

app.post('/mcp', async (req, res) => {
  try {
    const sessionId = req.headers['mcp-session-id'];
    let transport;
    if (sessionId && sessions.has(sessionId)) {
      transport = sessions.get(sessionId);
    } else if (!sessionId && isInitializeRequest(req.body)) {
      transport = new StreamableHTTPServerTransport({
        sessionIdGenerator: () => randomUUID(),
        onsessioninitialized: (id) => sessions.set(id, transport),
      });
      transport.onclose = () => {
        const id = transport.sessionId;
        if (id) sessions.delete(id);
      };
      await buildServer().connect(transport);
    } else {
      res.status(400).json({
        jsonrpc: '2.0',
        error: { code: -32000, message: 'Bad Request: No valid session ID provided' },
        id: null,
      });
      return;
    }
    await transport.handleRequest(req, res, req.body);
  } catch (error) {
    console.error('MCP SDK acceptance request failed', error);
    if (!res.headersSent) {
      res.status(500).json({
        jsonrpc: '2.0',
        error: { code: -32603, message: 'Internal server error' },
        id: null,
      });
    }
  }
});

app.get('/healthz', (_req, res) => res.json({ status: 'ok', writeCalls }));

const listening = app.listen(0, '127.0.0.1', () => {
  console.log(`MCP_SDK_ACCEPTANCE_READY ${listening.address().port}`);
});

process.on('SIGTERM', () => listening.close(() => process.exit(0)));
process.on('SIGINT', () => listening.close(() => process.exit(0)));
