// Credentials are read from the process environment only.
// No function in this file prints, logs, or persists a credential value.
// This lab never loads a .env file automatically.

function present(value) {
  return typeof value === 'string' && value.trim().length > 0;
}

export function describeAuth(env = process.env) {
  return {
    bearerTokenPresent: present(env.BASALAM_BEARER_TOKEN),
    cookiePresent: present(env.BASALAM_COOKIE),
    csrfTokenPresent: present(env.BASALAM_CSRF_TOKEN),
    userIdConfigured: present(env.BASALAM_USER_ID),
  };
}

export function hasLiveCredentials(env = process.env) {
  return present(env.BASALAM_BEARER_TOKEN) || present(env.BASALAM_COOKIE);
}

export function getAuthHeaders(env = process.env, { includeCookie = true } = {}) {
  const headers = {};
  if (present(env.BASALAM_BEARER_TOKEN)) {
    const token = env.BASALAM_BEARER_TOKEN.trim();
    headers.Authorization = /^Bearer\s+/i.test(token) ? token : `Bearer ${token}`;
  }
  if (includeCookie && present(env.BASALAM_COOKIE)) {
    headers.Cookie = env.BASALAM_COOKIE.trim();
  }
  if (present(env.BASALAM_CSRF_TOKEN)) {
    // Optional hook for a future authorized session. The examined frontend
    // source did not show an explicit CSRF header, so this is not claimed as required.
    headers['X-CSRF-Token'] = env.BASALAM_CSRF_TOKEN.trim();
  }
  return headers;
}
