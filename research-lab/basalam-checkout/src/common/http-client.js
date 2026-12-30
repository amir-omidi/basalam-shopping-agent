import fs from 'node:fs';
import { getAuthHeaders } from './auth.js';
import { createRecorder, redactHeaders, redactObject, redactString, redactUrl } from './logger.js';

const CONFIG_URL = new URL('../../config/endpoints.json', import.meta.url);
const CONFIG = JSON.parse(fs.readFileSync(CONFIG_URL, 'utf8'));

export const ALLOWED_MODES = Object.freeze(['mock', 'live-read-only']);
const HTTP_METHODS = new Set(['GET', 'POST', 'PUT', 'PATCH', 'DELETE', 'HEAD', 'OPTIONS']);

export class SafetyError extends Error {
  constructor(code, message) {
    super(message);
    this.name = 'SafetyError';
    this.code = code;
  }
}

export class HttpError extends Error {
  constructor(status, body, record) {
    super(`HTTP ${status} from ${record.method} ${record.url}`);
    this.name = 'HttpError';
    this.status = status;
    this.body = body;
    this.record = record;
  }
}

export function resolveResearchMode(env = process.env) {
  const raw = typeof env.RESEARCH_MODE === 'string' ? env.RESEARCH_MODE.trim().toLowerCase() : '';
  if (!raw) return 'mock';
  if (!ALLOWED_MODES.includes(raw)) {
    throw new SafetyError(
      'INVALID_RESEARCH_MODE',
      `RESEARCH_MODE must be one of ${ALLOWED_MODES.join(', ')}; received ${JSON.stringify(raw)}.`,
    );
  }
  return raw;
}

function validateBaseUrl(urlLike, { mode, config = CONFIG }) {
  let url;
  try {
    url = new URL(urlLike);
  } catch {
    throw new SafetyError('INVALID_BASE_URL', `Invalid base URL: ${redactString(String(urlLike))}`);
  }
  if (url.username || url.password) {
    throw new SafetyError('URL_CREDENTIALS_FORBIDDEN', 'Credentials embedded in URLs are not allowed.');
  }

  if (mode === 'mock') {
    const mockHosts = new Set(config.hostAllowlist.mock || []);
    // Mock mode is intentionally restricted to the local loopback mock server.
    const loopback = url.hostname === '127.0.0.1' || url.hostname === 'localhost';
    if (!['http:', 'https:'].includes(url.protocol) || !loopback || !mockHosts.has(url.hostname)) {
      throw new SafetyError(
        'MOCK_HOST_FORBIDDEN',
        `Mock mode only permits local mock hosts (${[...mockHosts].join(', ')}); refusing ${url.hostname}.`,
      );
    }
  } else {
    const liveHosts = new Set(config.hostAllowlist.live || []);
    if (url.protocol !== 'https:' || !liveHosts.has(url.hostname)) {
      throw new SafetyError(
        'LIVE_HOST_NOT_ALLOWLISTED',
        `Host ${url.hostname} is not in the explicit live allowlist (${[...liveHosts].join(', ')}).`,
      );
    }
  }

  return url;
}

function buildQuery(pathname, query = {}) {
  const params = new URLSearchParams();
  for (const [key, value] of Object.entries(query || {})) {
    if (value === undefined || value === null) continue;
    if (Array.isArray(value)) {
      for (const item of value) params.append(key, String(item));
    } else {
      params.append(key, String(value));
    }
  }
  const serialized = params.toString();
  return serialized ? `${pathname}?${serialized}` : pathname;
}

function buildClientInfoHeader() {
  // Mirrors the observed first-party header shape but uses an explicitly
  // synthetic research device id. No real browser device/session id is copied.
  return JSON.stringify({
    platform: 'web',
    project: 'dalan',
    name: 'web.public',
    version: '4.0.39',
    deviceId: 'research-lab-mock',
  });
}

function applyPathParams(template, pathParams = {}) {
  return template.replace(/\{([a-zA-Z0-9_]+)\}/g, (_match, key) => {
    if (pathParams[key] === undefined || pathParams[key] === null) {
      throw new SafetyError('MISSING_PATH_PARAM', `Missing path parameter "{{${key}}}" for ${template}.`);
    }
    return encodeURIComponent(String(pathParams[key]));
  });
}

function truncateForRecord(value, limit = 12000) {
  const serialized = JSON.stringify(value);
  if (serialized === undefined) return value;
  if (serialized.length <= limit) return value;
  return { truncated: true, preview: `${serialized.slice(0, limit)}…` };
}

export function createHttpClient(options = {}) {
  const env = options.env || process.env;
  const mode = options.mode || resolveResearchMode(env);
  if (!ALLOWED_MODES.includes(mode)) {
    throw new SafetyError('INVALID_RESEARCH_MODE', `Unsupported mode: ${mode}`);
  }

  const config = options.config || CONFIG;
  const recorder = options.recorder || createRecorder('http');
  const timeoutMs = Number(options.timeoutMs || env.RESEARCH_TIMEOUT_MS || config.timeouts?.requestMs || 15000);
  if (!Number.isFinite(timeoutMs) || timeoutMs <= 0) {
    throw new SafetyError('INVALID_TIMEOUT', 'timeoutMs must be a positive number.');
  }

  let mockBase = null;
  if (mode === 'mock') {
    if (!options.mockBaseUrl) {
      throw new SafetyError(
        'MOCK_BASE_REQUIRED',
        'Mock mode requires a local mock server URL passed as mockBaseUrl (for example http://127.0.0.1:<port>).',
      );
    }
    mockBase = validateBaseUrl(options.mockBaseUrl, { mode, config });
  }

  function resolveBase(baseName) {
    if (mode === 'mock') return mockBase.origin;
    const client = config.clients?.[baseName];
    if (!client?.baseUrl) {
      throw new SafetyError('UNKNOWN_BASE', `Unknown base client "${baseName}".`);
    }
    validateBaseUrl(client.baseUrl, { mode, config });
    return client.baseUrl;
  }

  async function request(requestOptions = {}) {
    const method = String(requestOptions.method || '').toUpperCase();
    if (!HTTP_METHODS.has(method)) {
      throw new SafetyError('INVALID_METHOD', `Unsupported HTTP method: ${method || '(empty)'}`);
    }

    // Hard safety guard. There is deliberately no flag, environment variable,
    // or client option that can allow a state-changing live request.
    if (mode === 'live-read-only' && method !== 'GET') {
      throw new SafetyError(
        'LIVE_STATE_CHANGING_BLOCKED',
        `Hard safety guard: live ${method} requests are permanently rejected in live-read-only mode. No override exists.`,
      );
    }

    const baseName = requestOptions.base || 'internal';
    const baseUrl = requestOptions.baseUrl || resolveBase(baseName);
    validateBaseUrl(baseUrl, { mode, config });

    const rawPath = String(requestOptions.path || '');
    if (!rawPath.startsWith('/') || rawPath.startsWith('//') || rawPath.includes('\\')) {
      throw new SafetyError('INVALID_PATH', 'Request path must be a single absolute path beginning with "/" and not "//".');
    }
    const pathWithQuery = buildQuery(rawPath, requestOptions.query);
    const url = new URL(pathWithQuery, baseUrl).toString();
    const parsedFinalUrl = validateBaseUrl(url, { mode, config });
    if (parsedFinalUrl.origin !== new URL(baseUrl).origin) {
      throw new SafetyError('ORIGIN_CHANGED', 'Resolved request URL changed origin unexpectedly.');
    }
    if (requestOptions.signal) {
      // A caller-supplied abort signal is not needed for this lab; reject to keep
      // a single timeout/redirect/retry policy.
      throw new SafetyError('SIGNAL_UNSUPPORTED', 'Caller-supplied signals are not supported by the lab client.');
    }

    if (method === 'GET' && requestOptions.body !== undefined) {
      throw new SafetyError('GET_BODY_FORBIDDEN', 'GET requests must not include a body.');
    }

    const headers = {};
    if (baseName === 'internal' || baseName === 'internalInactive') {
      headers['X-Client-Info'] = buildClientInfoHeader();
    }
    headers.Accept = 'application/json';
    const authHeaders = getAuthHeaders(env, { includeCookie: baseName !== 'officialGateway' });
    Object.assign(headers, authHeaders);
    if (requestOptions.headers) {
      Object.assign(headers, requestOptions.headers);
    }
    let serializedBody;
    if (requestOptions.body !== undefined) {
      if (!headers['Content-Type'] && !headers['content-type']) {
        headers['Content-Type'] = 'application/json';
      }
      serializedBody = JSON.stringify(requestOptions.body);
    }

    // Deliberate policy: no retry loop at all. State-changing methods are never
    // retried, and the lab does not implement automatic retries for reads either.
    // Redirects are never followed automatically.
    let response;
    const startedAt = Date.now();
    try {
      response = await fetch(url, {
        method,
        headers,
        body: serializedBody,
        redirect: 'manual',
        signal: AbortSignal.timeout(timeoutMs),
      });
    } catch (error) {
      const safeError = redactString(String(error?.message || error));
      recorder.add('http_error', {
        mode,
        method,
        url: redactUrl(url),
        requestHeaders: redactHeaders(headers),
        requestBody: truncateForRecord(redactObject(requestOptions.body)),
        error: safeError,
        durationMs: Date.now() - startedAt,
      });
      throw error;
    }

    const responseText = await response.text();
    let responseBody = responseText;
    const contentType = response.headers.get('content-type') || '';
    if (responseText && (contentType.includes('json') || /^[\s]*[[{]/.test(responseText))) {
      try {
        responseBody = JSON.parse(responseText);
      } catch {
        responseBody = responseText;
      }
    }

    const responseHeaders = {};
    for (const [key, value] of response.headers.entries()) {
      responseHeaders[key] = value;
    }

    const record = recorder.add('http_exchange', {
      mode,
      method,
      base: baseName,
      url: redactUrl(url),
      requestHeaders: redactHeaders(headers),
      requestBody: truncateForRecord(redactObject(requestOptions.body)),
      status: response.status,
      ok: response.ok,
      contentType,
      responseHeaders: redactHeaders(responseHeaders),
      responseBody: truncateForRecord(redactObject(responseBody)),
      durationMs: Date.now() - startedAt,
    });

    if (response.status >= 300 && response.status < 400) {
      throw new SafetyError(
        'REDIRECT_BLOCKED',
        `Redirect response ${response.status} was not followed (redirects are disabled by policy).`,
      );
    }

    if (!response.ok && requestOptions.throwOnHttpError !== false) {
      throw new HttpError(response.status, responseBody, record);
    }

    return {
      status: response.status,
      ok: response.ok,
      contentType,
      body: responseBody,
      headers: redactHeaders(responseHeaders),
      record,
    };
  }

  async function requestOperation(operationKey, requestOptions = {}) {
    const endpoint = config.endpoints?.[operationKey];
    if (!endpoint) {
      throw new SafetyError('UNKNOWN_OPERATION', `Unknown endpoint operation "${operationKey}".`);
    }
    const path = applyPathParams(endpoint.path, requestOptions.pathParams);
    return request({
      base: endpoint.base,
      method: endpoint.method,
      path,
      query: requestOptions.query,
      body: requestOptions.body,
      headers: requestOptions.headers,
      endpointKey: operationKey,
      throwOnHttpError: requestOptions.throwOnHttpError,
    });
  }

  return {
    mode,
    config,
    timeoutMs,
    recorder,
    records: recorder.events,
    request,
    requestOperation,
  };
}

export { CONFIG as ENDPOINT_CONFIG };
