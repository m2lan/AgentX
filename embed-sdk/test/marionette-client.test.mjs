import { test } from 'node:test';
import assert from 'node:assert/strict';
import net from 'node:net';
import {
  createMarionetteClient,
  unwrapWebDriverValue,
} from '../acceptance/marionette.mjs';

function frame(value) {
  const payload = JSON.stringify(value);
  return `${Buffer.byteLength(payload, 'utf8')}:${payload}`;
}

async function withFakeMarionette(handler, greeting = {
  applicationType: 'gecko',
  marionetteProtocol: 3,
}) {
  const requests = [];
  const server = net.createServer((socket) => {
    socket.write(frame(greeting));
    let buffer = Buffer.alloc(0);
    socket.on('data', (chunk) => {
      buffer = Buffer.concat([buffer, chunk]);
      for (;;) {
        const separator = buffer.indexOf(':');
        if (separator < 0) break;
        const header = buffer.subarray(0, separator).toString('ascii');
        if (!/^[0-9]+$/.test(header)) break;
        const length = Number(header);
        const end = separator + 1 + length;
        if (buffer.length < end) break;
        const payload = buffer.subarray(separator + 1, end).toString('utf8');
        buffer = buffer.subarray(end);
        const request = JSON.parse(payload);
        requests.push(request);
        handler(request, (response) => socket.write(frame(response)));
      }
    });
  });
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const { port } = server.address();
  const socket = net.connect(port, '127.0.0.1');
  await new Promise((resolve, reject) => {
    socket.once('connect', resolve);
    socket.once('error', reject);
  });
  const client = createMarionetteClient(socket);
  const close = async () => {
    socket.destroy();
    await new Promise((resolve) => server.close(resolve));
  };
  return { client, requests, close };
}

test('Marionette client handshakes and frames requests as [0,id,name,parameters]', async () => {
  const ctx = await withFakeMarionette((request, respond) => {
    assert.equal(request[0], 0);
    if (request[2] === 'WebDriver:NewSession') {
      respond([1, request[1], null, { sessionId: 'sess-fake' }]);
    } else if (request[2] === 'WebDriver:ExecuteScript') {
      respond([1, request[1], null, { value: { status: 'passed' } }]);
    }
  });
  try {
    await ctx.client.handshake;
    const session = await ctx.client.send('WebDriver:NewSession', {});
    assert.equal(session.sessionId, 'sess-fake');
    const executed = await ctx.client.send('WebDriver:ExecuteScript', {
      script: 'return 1;',
      args: [],
    });
    assert.deepEqual(unwrapWebDriverValue(executed), { status: 'passed' });
    assert.deepEqual(ctx.requests, [
      [0, 1, 'WebDriver:NewSession', {}],
      [0, 2, 'WebDriver:ExecuteScript', { script: 'return 1;', args: [] }],
    ]);
  } finally {
    await ctx.close();
  }
});

test('Marionette client rejects error responses with the fixed error code', async () => {
  const ctx = await withFakeMarionette((request, respond) => {
    respond([1, request[1], {
      error: 'no such element',
      message: 'internal detail',
      stacktrace: '',
    }, null]);
  });
  try {
    await ctx.client.handshake;
    await assert.rejects(
      ctx.client.send('WebDriver:ExecuteScript', { script: 'return 1;', args: [] }),
      /Firefox Marionette command failed: no such element/,
    );
  } finally {
    await ctx.close();
  }
});

test('Marionette client rejects an unexpected handshake', async () => {
  const ctx = await withFakeMarionette(
    () => {},
    { applicationType: 'chrome', marionetteProtocol: 3 },
  );
  try {
    await assert.rejects(ctx.client.handshake, /unexpected Firefox Marionette handshake/);
  } finally {
    await ctx.close();
  }
});

test('unwrapWebDriverValue unwraps only the single-key value envelope', () => {
  assert.deepEqual(unwrapWebDriverValue({ value: { status: 'passed' } }), { status: 'passed' });
  assert.equal(unwrapWebDriverValue({ value: null }), null);
  assert.deepEqual(unwrapWebDriverValue({ value: 1, other: 2 }), { value: 1, other: 2 });
});
