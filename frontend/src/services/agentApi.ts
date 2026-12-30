import type {
  AgentEvent,
  AgentMode,
  RecommendedProduct,
  ShoppingResponse,
} from '../types/agent';
import { isBasalamProductUrl } from '../utils/format';

export const API_BASE_URL = (
  import.meta.env.VITE_API_BASE_URL ?? '/api'
).replace(/\/+$/, '');

const POLL_INTERVAL_MS = 600;
const SESSION_TIMEOUT_MS = 120_000;
const MAX_CONSECUTIVE_NETWORK_ERRORS = 3;
const UNKNOWN_PRICE_LABEL = 'نامشخص';
const tomanFormatter = new Intl.NumberFormat('fa-IR', {
  maximumFractionDigits: 1,
});

/**
 * Real backend is the default. Mock is available only when explicitly
 * selected for development/testing; there is no automatic fallback.
 */
export function getAgentMode(): AgentMode {
  return import.meta.env.DEV && import.meta.env.VITE_AGENT_MODE === 'mock'
    ? 'mock'
    : 'real';
}

export type SubmitShoppingRequestOptions = {
  signal?: AbortSignal;
  onEvent?: (event: AgentEvent) => void;
};

/**
 * Single frontend entry point for submitting a shopping request.
 * Mock and real implementations are isolated and never mixed.
 *
 * Real backend lifecycle:
 *   POST {API_BASE_URL}/request  { text }
 *   GET  {API_BASE_URL}/state?sessionId=...  (poll until terminal state)
 */
export async function submitShoppingRequest(
  query: string,
  options: SubmitShoppingRequestOptions = {},
): Promise<ShoppingResponse> {
  if (import.meta.env.DEV && import.meta.env.VITE_AGENT_MODE === 'mock') {
    const { runMockShoppingRequest } = await import('./mockAgent');
    return runMockShoppingRequest(query, options);
  }
  return submitRealShoppingRequest(query, options);
}

type BackendView = {
  state: string;
  busy: boolean;
  awaitingUser: boolean;
  assistantMessage: string | null;
  error: string | null;
  progress: string[];
  recommendations: unknown;
};

type RequestScope = {
  signal: AbortSignal;
  readonly timedOut: boolean;
  dispose: () => void;
};

type StartResponse = {
  sessionId: string;
  state: string;
};

function createRequestScope(externalSignal?: AbortSignal): RequestScope {
  const controller = new AbortController();
  let timedOut = false;
  const timeoutId = window.setTimeout(() => {
    timedOut = true;
    controller.abort();
  }, SESSION_TIMEOUT_MS);

  const onExternalAbort = () => controller.abort();
  if (externalSignal) {
    if (externalSignal.aborted) {
      controller.abort();
    } else {
      externalSignal.addEventListener('abort', onExternalAbort, { once: true });
    }
  }

  return {
    signal: controller.signal,
    get timedOut() {
      return timedOut;
    },
    dispose() {
      window.clearTimeout(timeoutId);
      externalSignal?.removeEventListener('abort', onExternalAbort);
    },
  };
}

async function submitRealShoppingRequest(
  query: string,
  { signal, onEvent }: SubmitShoppingRequestOptions = {},
): Promise<ShoppingResponse> {
  const text = query.trim();
  if (text.length === 0) {
    throw new Error('متن درخواست خالی است.');
  }

  const requestScope = createRequestScope(signal);
  try {
    const started = await startBackendRequest(text, requestScope.signal);
    const events: AgentEvent[] = [];
    let progressSnapshot: string[] = [];
    let eventCounter = 0;
    let consecutiveNetworkErrors = 0;

    const emitProgress = (progress: string[]) => {
      const delta = findNewProgress(progressSnapshot, progress);
      progressSnapshot = delta.nextSnapshot;

      for (let index = 0; index < delta.appended.length; index += 1) {
        const event: AgentEvent = {
          id: `${started.sessionId}-progress-${eventCounter}`,
          type: 'progress',
          message: delta.appended[index],
          // The backend exposes no timestamps. This is the real client
          // observation time when the progress entry was first received.
          timestamp: new Date().toISOString(),
          status: 'completed',
          metadata: {
            source: 'backend-progress',
            sessionId: started.sessionId,
            progressIndex: eventCounter,
            backendIndex: delta.startIndex + index,
            timestampSource: 'client-observation',
          },
        };
        eventCounter += 1;
        events.push(event);
        onEvent?.(event);
      }
    };

    while (true) {
      let response: Response;
      try {
        response = await fetch(
          `${API_BASE_URL}/state?sessionId=${encodeURIComponent(started.sessionId)}`,
          {
            method: 'GET',
            headers: { Accept: 'application/json' },
            cache: 'no-store',
            signal: requestScope.signal,
          },
        );
      } catch (error) {
        if (isAbortLike(error)) {
          throw error;
        }
        consecutiveNetworkErrors += 1;
        if (consecutiveNetworkErrors >= MAX_CONSECUTIVE_NETWORK_ERRORS) {
          throw new Error(
            'ارتباط با سرور در حین پردازش درخواست قطع شد. لطفاً دوباره تلاش کن.',
          );
        }
        await wait(POLL_INTERVAL_MS, requestScope.signal);
        continue;
      }

      consecutiveNetworkErrors = 0;

      if (!response.ok) {
        const serverMessage = await readErrorMessage(response);
        if (response.status === 404) {
          throw new Error(
            serverMessage ?? 'نشست پردازش پیدا نشد یا منقضی شده است.',
          );
        }
        if (!serverMessage && response.status >= 500) {
          throw new Error(
            'ارتباط با سرور در حین پردازش درخواست قطع شد. لطفاً دوباره تلاش کن.',
          );
        }
        throw new Error(
          serverMessage ??
            `دریافت وضعیت درخواست با خطا مواجه شد (کد ${response.status}).`,
        );
      }

      let payload: unknown;
      try {
        payload = await response.json();
      } catch (error) {
        if (isAbortLike(error)) {
          throw error;
        }
        throw new Error('پاسخ سرور قابل خواندن نبود.');
      }

      const view = parseBackendView(payload);
      emitProgress(view.progress);

      if (view.error && view.error.trim().length > 0) {
        throw new Error(view.error);
      }
      if (view.state === 'FAILED') {
        throw new Error('پردازش درخواست با خطا مواجه شد.');
      }
      if (view.awaitingUser) {
        const question =
          view.assistantMessage && view.assistantMessage.trim().length > 0
            ? ` ${view.assistantMessage.trim()}`
            : '';
        throw new Error(
          `برای ادامه، پاسخ به پرسش زیر لازم است اما پاسخ‌دهی در این نسخه فعال نیست:${question}`,
        );
      }
      if (view.state === 'PRESENT' && !view.busy) {
        return {
          products: mapBackendRecommendations(view.recommendations),
          events,
        };
      }
      if (!isActiveSearchState(view.state)) {
        throw new Error(
          `نشست در وضعیت غیرمنتظره «${view.state}» قرار گرفت.`,
        );
      }

      await wait(POLL_INTERVAL_MS, requestScope.signal);
    }
  } catch (error) {
    if (requestScope.timedOut) {
      throw new Error(
        'زمان انتظار برای پاسخ سرور بیش از حد طولانی شد. لطفاً دوباره تلاش کن.',
      );
    }
    if (isAbortLike(error)) {
      throw createAbortError();
    }
    throw error;
  } finally {
    requestScope.dispose();
  }
}

async function startBackendRequest(
  text: string,
  signal: AbortSignal,
): Promise<StartResponse> {
  let response: Response;
  try {
    response = await fetch(`${API_BASE_URL}/request`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        Accept: 'application/json',
      },
      body: JSON.stringify({ text }),
      signal,
    });
  } catch (error) {
    if (isAbortLike(error)) {
      throw error;
    }
    throw new Error(
      'ارتباط با سرور برقرار نشد. لطفاً از فعال بودن سرویس مطمئن شو.',
    );
  }

  if (!response.ok) {
    const serverMessage = await readErrorMessage(response);
    if (!serverMessage && response.status >= 500) {
      throw new Error(
        'ارتباط با سرور برقرار نشد. لطفاً از فعال بودن سرویس مطمئن شو.',
      );
    }
    throw new Error(
      serverMessage ??
        `ارسال درخواست با خطا مواجه شد (کد ${response.status}).`,
    );
  }

  let payload: unknown;
  try {
    payload = await response.json();
  } catch (error) {
    if (isAbortLike(error)) {
      throw error;
    }
    throw new Error('پاسخ سرور قابل خواندن نبود.');
  }

  if (
    !isRecord(payload) ||
    typeof payload.sessionId !== 'string' ||
    payload.sessionId.trim().length === 0
  ) {
    throw new Error('پاسخ سرور ساختار معتبری ندارد.');
  }

  return {
    sessionId: payload.sessionId,
    state: typeof payload.state === 'string' ? payload.state : '',
  };
}

function parseBackendView(payload: unknown): BackendView {
  if (
    !isRecord(payload) ||
    typeof payload.state !== 'string' ||
    !Array.isArray(payload.progress) ||
    !payload.progress.every((item) => typeof item === 'string')
  ) {
    throw new Error('پاسخ سرور ساختار معتبری ندارد.');
  }

  return {
    state: payload.state,
    busy: payload.busy === true,
    awaitingUser: payload.awaitingUser === true,
    assistantMessage:
      typeof payload.assistantMessage === 'string'
        ? payload.assistantMessage
        : null,
    error: typeof payload.error === 'string' ? payload.error : null,
    progress: payload.progress,
    recommendations: payload.recommendations,
  };
}

function isActiveSearchState(state: string): boolean {
  return (
    state === 'UNDERSTAND' || state === 'SEARCH_LOOP' || state === 'PRESENT'
  );
}

async function readErrorMessage(response: Response): Promise<string | null> {
  try {
    const body = (await response.json()) as {
      message?: unknown;
      error?: unknown;
    };
    const message =
      typeof body.message === 'string'
        ? body.message
        : typeof body.error === 'string'
          ? body.error
          : null;
    return message && message.trim().length > 0 ? message : null;
  } catch (error) {
    if (isAbortLike(error)) {
      throw error;
    }
    return null;
  }
}

function wait(ms: number, signal: AbortSignal): Promise<void> {
  return new Promise((resolve, reject) => {
    if (signal.aborted) {
      reject(createAbortError());
      return;
    }
    const timer = window.setTimeout(() => {
      signal.removeEventListener('abort', onAbort);
      resolve();
    }, ms);
    function onAbort() {
      window.clearTimeout(timer);
      reject(createAbortError());
    }
    signal.addEventListener('abort', onAbort, { once: true });
  });
}

function createAbortError(): DOMException {
  return new DOMException('Aborted', 'AbortError');
}

function isAbortLike(error: unknown): boolean {
  return (
    typeof error === 'object' &&
    error !== null &&
    'name' in error &&
    (error as { name?: unknown }).name === 'AbortError'
  );
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

/**
 * Detect progress entries appended since the previous poll, including the
 * backend's 100-entry oldest-first eviction. This keeps events duplicate-free
 * and in backend order without inventing progress entries.
 */
export function findNewProgress(
  previous: string[],
  current: string[],
): { appended: string[]; nextSnapshot: string[]; startIndex: number } {
  if (current.length === 0) {
    return { appended: [], nextSnapshot: [], startIndex: 0 };
  }
  if (previous.length === 0) {
    return {
      appended: [...current],
      nextSnapshot: [...current],
      startIndex: 0,
    };
  }
  if (
    current.length >= previous.length &&
    previous.every((message, index) => message === current[index])
  ) {
    return {
      appended: current.slice(previous.length),
      nextSnapshot: [...current],
      startIndex: previous.length,
    };
  }

  for (let shift = 0; shift <= previous.length; shift += 1) {
    const overlapLength = previous.length - shift;
    if (overlapLength > current.length) {
      continue;
    }
    let matches = true;
    for (let index = 0; index < overlapLength; index += 1) {
      if (previous[shift + index] !== current[index]) {
        matches = false;
        break;
      }
    }
    if (matches) {
      return {
        appended: current.slice(overlapLength),
        nextSnapshot: [...current],
        startIndex: overlapLength,
      };
    }
  }

  return {
    appended: [...current],
    nextSnapshot: [...current],
    startIndex: 0,
  };
}

/**
 * Explicit Rial-to-Toman conversion for the fallback case where the backend
 * provides only raw Rial. Prefer backend `priceDisplay` whenever available.
 */
export function formatRialAsToman(rawRial: number): string | undefined {
  if (!Number.isFinite(rawRial) || rawRial < 0) {
    return undefined;
  }
  return `${tomanFormatter.format(rawRial / 10)} تومان`;
}

export function resolveBackendPriceLabel(
  priceDisplay: unknown,
  priceRaw: unknown,
): string | undefined {
  if (typeof priceDisplay === 'string') {
    const display = priceDisplay.trim();
    if (display.length > 0 && display !== UNKNOWN_PRICE_LABEL) {
      return display;
    }
  }
  if (
    typeof priceRaw === 'number' &&
    Number.isFinite(priceRaw) &&
    priceRaw >= 0
  ) {
    return formatRialAsToman(priceRaw);
  }
  return undefined;
}

export function mapBackendRecommendation(
  value: unknown,
): RecommendedProduct | null {
  if (!isRecord(value)) {
    return null;
  }

  const rawId = value.id;
  const id =
    typeof rawId === 'number' && Number.isFinite(rawId)
      ? String(rawId)
      : typeof rawId === 'string' && rawId.trim().length > 0
        ? rawId
        : null;
  if (
    id === null ||
    typeof value.title !== 'string' ||
    value.title.trim().length === 0
  ) {
    return null;
  }

  const description =
    typeof value.summary === 'string' && value.summary.trim().length > 0
      ? value.summary
      : undefined;
  const imageUrl =
    typeof value.imageUrl === 'string' && value.imageUrl.trim().length > 0
      ? value.imageUrl
      : undefined;
  const sellerName =
    typeof value.vendor === 'string' && value.vendor.trim().length > 0
      ? value.vendor
      : undefined;
  const productUrl =
    typeof value.productUrl === 'string' &&
    isBasalamProductUrl(value.productUrl)
      ? value.productUrl
      : '';

  return {
    id,
    name: value.title,
    description,
    priceLabel: resolveBackendPriceLabel(value.priceDisplay, value.priceRaw),
    imageUrl,
    productUrl,
    sellerName,
  };
}

function mapBackendRecommendations(value: unknown): RecommendedProduct[] {
  if (!Array.isArray(value)) {
    throw new Error('پاسخ سرور ساختار معتبری ندارد.');
  }
  return value
    .map(mapBackendRecommendation)
    .filter((product): product is RecommendedProduct => product !== null);
}
