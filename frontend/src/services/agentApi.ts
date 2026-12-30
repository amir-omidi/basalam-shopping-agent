import type {
  AgentEvent,
  AgentMode,
  RecommendedProduct,
  ShoppingResponse,
} from '../types/agent';
import { isBasalamProductUrl } from '../utils/format';
import { runMockShoppingRequest } from './mockAgent';

export const API_BASE_URL = (
  import.meta.env.VITE_API_BASE_URL ?? '/api'
).replace(/\/+$/, '');

/**
 * `mock` is the default so the frontend runs standalone without a backend.
 * Set `VITE_AGENT_MODE=real` to call the future Java HTTP API.
 */
export function getAgentMode(): AgentMode {
  return import.meta.env.VITE_AGENT_MODE === 'real' ? 'real' : 'mock';
}

export type SubmitShoppingRequestOptions = {
  signal?: AbortSignal;
  onEvent?: (event: AgentEvent) => void;
};

/**
 * Single frontend entry point for submitting a shopping request.
 * Mock and real implementations are isolated and never mixed.
 *
 * Future Java HTTP contract (to be finalized with the backend):
 *   POST {API_BASE_URL}/shopping-requests
 *   Request:  { "query": string }
 *   Response: { "products": RecommendedProduct[], "events": AgentEvent[] }
 */
export async function submitShoppingRequest(
  query: string,
  options: SubmitShoppingRequestOptions = {},
): Promise<ShoppingResponse> {
  if (getAgentMode() === 'mock') {
    return runMockShoppingRequest(query, options);
  }
  return submitRealShoppingRequest(query, options);
}

async function submitRealShoppingRequest(
  query: string,
  { signal, onEvent }: SubmitShoppingRequestOptions = {},
): Promise<ShoppingResponse> {
  let response: Response;
  try {
    response = await fetch(`${API_BASE_URL}/shopping-requests`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        Accept: 'application/json',
      },
      body: JSON.stringify({ query }),
      signal,
    });
  } catch (error) {
    if (error instanceof DOMException && error.name === 'AbortError') {
      throw error;
    }
    throw new Error('ارتباط با سرور برقرار نشد. لطفاً از فعال بودن سرویس مطمئن شو.');
  }

  if (!response.ok) {
    let message = `درخواست با خطا مواجه شد (کد ${response.status}).`;
    try {
      const body = (await response.json()) as { message?: unknown; error?: unknown };
      const serverMessage =
        typeof body.message === 'string'
          ? body.message
          : typeof body.error === 'string'
            ? body.error
            : null;
      if (serverMessage && serverMessage.trim().length > 0) {
        message = serverMessage;
      }
    } catch {
      // Keep the generic status message when the error body is not JSON.
    }
    throw new Error(message);
  }

  let payload: unknown;
  try {
    payload = await response.json();
  } catch {
    throw new Error('پاسخ سرور قابل خواندن نبود.');
  }

  if (
    typeof payload !== 'object' ||
    payload === null ||
    !Array.isArray((payload as ShoppingResponse).products) ||
    !Array.isArray((payload as ShoppingResponse).events)
  ) {
    throw new Error('پاسخ سرور ساختار معتبری ندارد.');
  }

  const raw = payload as ShoppingResponse;
  const events = raw.events.filter(isValidEvent);
  const products = raw.products
    .map(normalizeProduct)
    .filter((product): product is RecommendedProduct => product !== null);

  // Batch response support. If the future backend streams events, call
  // `onEvent` as each streamed event arrives instead of replaying at the end.
  for (const event of events) {
    onEvent?.(event);
  }

  return { products, events };
}

function isValidEvent(value: unknown): value is AgentEvent {
  if (typeof value !== 'object' || value === null) {
    return false;
  }
  const event = value as Partial<AgentEvent>;
  return (
    typeof event.id === 'string' &&
    typeof event.type === 'string' &&
    typeof event.message === 'string' &&
    typeof event.timestamp === 'string' &&
    (event.status === 'running' ||
      event.status === 'completed' ||
      event.status === 'failed')
  );
}

function normalizeProduct(value: unknown): RecommendedProduct | null {
  if (typeof value !== 'object' || value === null) {
    return null;
  }
  const product = value as Partial<RecommendedProduct>;
  if (
    (typeof product.id !== 'string' && typeof product.id !== 'number') ||
    typeof product.name !== 'string' ||
    product.name.trim().length === 0
  ) {
    return null;
  }

  return {
    id: String(product.id),
    name: product.name,
    description:
      typeof product.description === 'string' ? product.description : undefined,
    price:
      typeof product.price === 'number' && Number.isFinite(product.price)
        ? product.price
        : undefined,
    priceLabel:
      typeof product.priceLabel === 'string' ? product.priceLabel : undefined,
    imageUrl:
      typeof product.imageUrl === 'string' ? product.imageUrl : undefined,
    // Never construct or repair a product URL; keep it only if valid.
    productUrl: isBasalamProductUrl(product.productUrl) ? product.productUrl : '',
    sellerName:
      typeof product.sellerName === 'string' ? product.sellerName : undefined,
  };
}
