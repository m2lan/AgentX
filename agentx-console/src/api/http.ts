export class ConsoleApiError extends Error {
  readonly status: number;
  readonly code: string;

  constructor(status: number, code: string, message: string) {
    super(message);
    this.name = 'ConsoleApiError';
    this.status = status;
    this.code = code;
  }
}

export interface RequestOptions {
  csrfToken?: string;
  signal?: AbortSignal;
}

/**
 * Same-origin console request. It never sends an admin API key; writes use the
 * caller's per-session CSRF token from memory. The HttpOnly session cookie is
 * attached by the browser.
 */
export async function request<T>(
  method: string,
  path: string,
  body?: unknown,
  options: RequestOptions = {},
): Promise<T> {
  const headers: Record<string, string> = { Accept: 'application/json' };
  if (body !== undefined) {
    headers['Content-Type'] = 'application/json';
  }
  if (method !== 'GET' && options.csrfToken) {
    headers['X-AgentX-CSRF-Token'] = options.csrfToken;
  }
  let response: Response;
  try {
    response = await fetch(path, {
      method,
      headers,
      credentials: 'same-origin',
      body: body === undefined ? undefined : JSON.stringify(body),
      signal: options.signal,
    });
  } catch (error) {
    if (error instanceof DOMException && error.name === 'AbortError') {
      throw error;
    }
    throw new ConsoleApiError(0, 'network_error', '无法连接服务端，请检查网络后重试');
  }
  if (!response.ok) {
    let code = 'request_failed';
    let message = `请求失败（HTTP ${response.status}）`;
    try {
      const text = await response.text();
      if (text) {
        const parsed = JSON.parse(text) as { code?: string; message?: string };
        if (parsed.code) code = parsed.code;
        if (parsed.message) message = parsed.message;
      }
    } catch {
      // Keep the safe generic message.
    }
    throw new ConsoleApiError(response.status, code, message);
  }
  if (response.status === 204) {
    return undefined as T;
  }
  return (await response.json()) as T;
}

export async function requestForm<T>(
  path: string,
  form: FormData,
  options: RequestOptions = {},
): Promise<T> {
  const headers: Record<string, string> = { Accept: 'application/json' };
  if (options.csrfToken) {
    headers['X-AgentX-CSRF-Token'] = options.csrfToken;
  }
  let response: Response;
  try {
    response = await fetch(path, {
      method: 'POST',
      headers,
      credentials: 'same-origin',
      body: form,
      signal: options.signal,
    });
  } catch (error) {
    if (error instanceof DOMException && error.name === 'AbortError') {
      throw error;
    }
    throw new ConsoleApiError(0, 'network_error', '无法连接服务端，请检查网络后重试');
  }
  if (!response.ok) {
    let code = 'request_failed';
    let message = `请求失败（HTTP ${response.status}）`;
    try {
      const text = await response.text();
      if (text) {
        const parsed = JSON.parse(text) as { code?: string; message?: string };
        if (parsed.code) code = parsed.code;
        if (parsed.message) message = parsed.message;
      }
    } catch {
      // Keep the safe generic message.
    }
    throw new ConsoleApiError(response.status, code, message);
  }
  return (await response.json()) as T;
}
