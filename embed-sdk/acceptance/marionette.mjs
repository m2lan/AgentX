/**
 * Minimal Firefox Marionette protocol v3 client used by the zero-dependency
 * browser acceptance harness. Requests are length-prefixed JSON arrays
 * `[0, id, name, parameters]`; the server greets with a handshake object and
 * then replies with `[1, id, error, result]`.
 */

export function createMarionetteClient(socket) {
  let buffer = Buffer.alloc(0);
  let ready = false;
  let nextId = 1;
  const pending = new Map();
  let settleHandshake;
  const handshake = new Promise((resolve, reject) => {
    settleHandshake = { resolve, reject };
  });
  const failAll = (messageText) => {
    if (!ready && settleHandshake) settleHandshake.reject(new Error(messageText));
    for (const entry of pending.values()) entry.reject(new Error(messageText));
    pending.clear();
  };
  socket.on('data', (chunk) => {
    buffer = Buffer.concat([buffer, chunk]);
    for (;;) {
      const separator = buffer.indexOf(':');
      if (separator < 0) break;
      const header = buffer.subarray(0, separator).toString('ascii');
      if (!/^[0-9]+$/.test(header)) {
        socket.destroy(new Error('invalid Firefox Marionette frame header'));
        return;
      }
      const length = Number(header);
      const end = separator + 1 + length;
      if (buffer.length < end) break;
      const payload = buffer.subarray(separator + 1, end).toString('utf8');
      buffer = buffer.subarray(end);
      let decoded;
      try {
        decoded = JSON.parse(payload);
      } catch {
        continue;
      }
      if (!ready) {
        ready = true;
        if (!decoded || decoded.applicationType !== 'gecko'
            || decoded.marionetteProtocol !== 3) {
          settleHandshake.reject(new Error('unexpected Firefox Marionette handshake'));
        } else {
          settleHandshake.resolve();
        }
        continue;
      }
      if (!Array.isArray(decoded)) continue;
      const [type, id, error, result] = decoded;
      const entry = pending.get(id);
      if (!entry) continue;
      pending.delete(id);
      if (type !== 1 || error) {
        const code = error && typeof error === 'object' && typeof error.error === 'string'
          ? `: ${error.error}` : '';
        entry.reject(new Error(`Firefox Marionette command failed${code}`));
      } else {
        entry.resolve(result);
      }
    }
  });
  socket.on('error', () => failAll('Firefox Marionette socket failed'));
  socket.on('close', () => failAll('Firefox Marionette socket closed'));
  const send = (name, parameters = {}) => new Promise((resolve, reject) => {
    const id = nextId++;
    pending.set(id, { resolve, reject });
    const payload = JSON.stringify([0, id, name, parameters]);
    try {
      socket.write(`${Buffer.byteLength(payload, 'utf8')}:${payload}`);
    } catch {
      pending.delete(id);
      reject(new Error('Firefox Marionette send failed'));
    }
  });
  return { handshake, send };
}

/**
 * Marionette wraps script results in `{value: ...}`. Keep a raw object that
 * merely happens to have a `value` property intact.
 */
export function unwrapWebDriverValue(result) {
  if (result && typeof result === 'object' && !Array.isArray(result)
      && Object.keys(result).length === 1 && 'value' in result) {
    return result.value;
  }
  return result;
}
