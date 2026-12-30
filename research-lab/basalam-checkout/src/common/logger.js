import fs from 'node:fs';
import path from 'node:path';

const SENSITIVE_KEY_RE = /(authorization|cookie|set-cookie|csrf|xsrf|token|secret|password|api[-_]?key)/i;

export function redactString(value) {
  if (typeof value !== 'string') return value;
  return value
    // Authorization / bearer values anywhere in a string.
    .replace(/Bearer\s+[A-Za-z0-9._~+/=-]+/gi, 'Bearer [REDACTED]')
    // JWT-shaped values (three dot-separated base64url chunks).
    .replace(/\beyJ[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\b/g, '[REDACTED_JWT]')
    // Key/value pairs commonly found in logs or query strings.
    .replace(/((?:access_token|refresh_token|id_token|token|secret|password|api[_-]?key|csrf|xsrf|cookie|authorization)\s*[:=]\s*)([^&\s,;]+)/gi, '$1[REDACTED]');
}

export function redactUrl(urlLike) {
  try {
    const url = new URL(String(urlLike));
    for (const key of [...url.searchParams.keys()]) {
      if (SENSITIVE_KEY_RE.test(key)) {
        url.searchParams.set(key, '[REDACTED]');
      }
    }
    if (url.username) url.username = '[REDACTED]';
    if (url.password) url.password = '[REDACTED]';
    return url.toString();
  } catch {
    return redactString(String(urlLike));
  }
}

export function redactHeaders(headers = {}) {
  const result = {};
  for (const [key, value] of Object.entries(headers || {})) {
    if (SENSITIVE_KEY_RE.test(key)) {
      result[key] = '[REDACTED]';
    } else if (Array.isArray(value)) {
      result[key] = value.map((entry) => redactString(String(entry)));
    } else if (value !== undefined) {
      result[key] = redactString(String(value));
    }
  }
  return result;
}

export function redactObject(value, seen = new WeakSet()) {
  if (value === null || value === undefined) return value;
  if (typeof value === 'string') return redactString(value);
  if (typeof value !== 'object') return value;
  if (seen.has(value)) return '[Circular]';
  seen.add(value);

  if (Array.isArray(value)) {
    return value.map((entry) => redactObject(entry, seen));
  }

  const result = {};
  for (const [key, entry] of Object.entries(value)) {
    // Booleans under credential-like keys are presence flags (for example
    // describeAuth()), not secret values. Strings/objects under those keys are
    // always redacted.
    if (SENSITIVE_KEY_RE.test(key) && typeof entry !== 'boolean') {
      result[key] = '[REDACTED]';
    } else {
      result[key] = redactObject(entry, seen);
    }
  }
  return result;
}

export function createRecorder(label = 'research') {
  const events = [];
  return {
    label,
    events,
    add(type, data = {}) {
      const event = {
        timestamp: new Date().toISOString(),
        type,
        ...redactObject(data),
      };
      events.push(event);
      return event;
    },
    snapshot(extra = {}) {
      return redactObject(extra);
    },
  };
}

export function writeResults(filePath, data) {
  const resolved = path.resolve(filePath);
  fs.mkdirSync(path.dirname(resolved), { recursive: true });
  fs.writeFileSync(resolved, `${JSON.stringify(redactObject(data), null, 2)}\n`, 'utf8');
  return resolved;
}

export function logLine(message, details = undefined) {
  const suffix = details === undefined ? '' : ` ${JSON.stringify(redactObject(details))}`;
  console.log(redactString(`[research-lab] ${message}${suffix}`));
}
