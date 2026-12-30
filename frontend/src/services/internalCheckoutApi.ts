import { API_BASE_URL } from './agentApi';
import type { RecommendedProduct } from '../types/agent';

/**
 * Backend-owned contract for the isolated purchase investigation workflow.
 * The frontend never builds endpoint URLs, request payloads, findings, counters,
 * or final conclusions itself. It only sends the selected product and renders
 * the session data returned by the Java backend.
 */

export type InternalCheckoutEvidenceLabel =
  | 'VERIFIED FACT'
  | 'SOURCE OBSERVATION'
  | 'MOCK TESTED'
  | 'LIVE READ-ONLY VERIFIED'
  | 'INFERENCE'
  | 'UNVERIFIED'
  | 'BLOCKED'
  | string;

export type InternalCheckoutRequestPreview = {
  operation: string;
  method: string;
  baseUrl: string;
  resolvedPath: string;
  url: string;
  headersDescription: Record<string, string>;
  query: Record<string, string>;
  body: unknown;
  evidence: InternalCheckoutEvidenceLabel;
  sideEffect: string;
  executionAllowed: boolean;
  liveReadOnlyAllowed: boolean;
  executionReason: string;
  payloadSemanticsVerified: boolean;
  payloadUncertainty: string;
  wrapperBehavior: string;
  destination: string;
};

export type InternalCheckoutExecutionResult = {
  operation: string;
  mode: string;
  status: string;
  evidence: InternalCheckoutEvidenceLabel;
  executed: boolean;
  synthetic: boolean;
  httpStatus: number | null;
  contentType: string | null;
  request: InternalCheckoutRequestPreview | null;
  parsedResponse: Record<string, unknown>;
  rawResponse: unknown;
  unknownFields: string[];
  unknownResponseStructure: boolean;
  limitations: string[];
  message: string;
};

export type CheckoutWorkflowOperation = {
  key: string;
  operationName: string;
  operationId: string;
  method: string;
  baseUrl: string;
  path: string;
  registeredPath: string;
  url: string;
  preview: InternalCheckoutRequestPreview;
  result: InternalCheckoutExecutionResult | null;
  executionMode: 'mock' | 'preview_only' | string;
  executionStatus: string;
  executionNote: string;
  evidence: InternalCheckoutEvidenceLabel;
  builderStatus: string;
  testStatus: string;
  sideEffect: string;
  liveExecutionAllowed: boolean;
  liveExecutionStatus: string;
  realBasalamExecution: boolean;
  financialOperation: boolean;
  realPayment?: string;
  limitations: string[];
  sourceReference: string;
};

export type CheckoutWorkflowStage = {
  id: string;
  order: number;
  title: string;
  subtitle: string;
  status: 'pending' | 'completed' | 'unverified' | string;
  eventMessage: string;
  explanation: string;
  operations: CheckoutWorkflowOperation[];
  limitations: string[];
  unresolvedNotice: string | null;
  technicalDetails: Record<string, unknown>;
};

export type CheckoutWorkflowProduct = {
  id: string;
  productId: number;
  sourceId: string | null;
  name: string;
  quantity: number;
  variationId: number | null;
  price: number | null;
  priceLabel: string | null;
  effectivePrice: number;
  priceSource: string;
  sellerName: string | null;
  description: string | null;
  productUrl: string | null;
  imageUrl: string | null;
  analysisNotes: string[];
};

export type CheckoutWorkflowSummary = {
  title: string;
  achievements: string[];
  limitations: string[];
  finalMessage: string;
  counts: {
    stagesTotal: number;
    stagesCompleted: number;
    stagesUnverified: number;
    operationsPrepared: number;
    mockExecutions: number;
    previewOnlyOperations: number;
    liveExecutions: number;
    realBasalamRequests: number;
    realBasketMutations: number;
    realPayments: number;
    endpointsReferenced: number;
  };
  evidence: InternalCheckoutEvidenceLabel;
  realPurchaseCompleted: boolean;
  realPaymentConfirmed: boolean;
  unresolvedTransitions: string[];
};

export type CheckoutWorkflowSession = {
  sessionId: string;
  workflow: string;
  title: string;
  subtitle: string;
  status: 'in_progress' | 'completed' | string;
  completed: boolean;
  totalStages: number;
  completedStages: number;
  nextStageId: string | null;
  product: CheckoutWorkflowProduct;
  stages: CheckoutWorkflowStage[];
  summary: CheckoutWorkflowSummary | null;
};

export class InternalCheckoutApiError extends Error {
  readonly status: number;
  readonly code: string;
  readonly validationErrors: string[];

  constructor(
    message: string,
    status: number,
    code: string,
    validationErrors: string[] = [],
  ) {
    super(message);
    this.name = 'InternalCheckoutApiError';
    this.status = status;
    this.code = code;
    this.validationErrors = validationErrors;
  }
}

const MODULE_BASE = `${API_BASE_URL}/internal-checkout`;

function isAbortError(error: unknown): boolean {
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

async function requestJson<T>(
  path: string,
  init: RequestInit,
  signal?: AbortSignal,
): Promise<T> {
  let response: Response;
  try {
    response = await fetch(`${MODULE_BASE}${path}`, {
      ...init,
      signal,
      cache: 'no-store',
    });
  } catch (error) {
    if (isAbortError(error)) throw error;
    throw new InternalCheckoutApiError(
      'ارتباط با بک‌اند برقرار نشد؛ بررسی خرید متوقف شد.',
      0,
      'BACKEND_UNAVAILABLE',
    );
  }

  let payload: unknown;
  try {
    payload = await response.json();
  } catch (error) {
    if (isAbortError(error)) throw error;
    throw new InternalCheckoutApiError(
      'پاسخ بک‌اند JSON معتبر نبود.',
      response.status,
      'INVALID_RESPONSE',
    );
  }

  if (!response.ok) {
    const record = isRecord(payload) ? payload : {};
    const message =
      typeof record.error === 'string' && record.error.trim().length > 0
        ? record.error
        : `درخواست با کد ${response.status} ناموفق بود.`;
    const code =
      typeof record.code === 'string' && record.code.trim().length > 0
        ? record.code
        : 'HTTP_ERROR';
    const validationErrors = Array.isArray(record.validationErrors)
      ? record.validationErrors.filter(
          (item): item is string => typeof item === 'string',
        )
      : [];
    throw new InternalCheckoutApiError(
      message,
      response.status,
      code,
      validationErrors,
    );
  }

  if (!isRecord(payload)) {
    throw new InternalCheckoutApiError(
      'ساختار پاسخ بک‌اند معتبر نبود.',
      response.status,
      'INVALID_RESPONSE',
    );
  }
  return payload as T;
}

function assertWorkflowSession(payload: CheckoutWorkflowSession): CheckoutWorkflowSession {
  if (
    typeof payload.sessionId !== 'string' ||
    !Array.isArray(payload.stages) ||
    !isRecord(payload.product)
  ) {
    throw new InternalCheckoutApiError(
      'داده‌های جلسهٔ بررسی خرید ناقص یا نامعتبر هستند.',
      200,
      'INVALID_RESPONSE',
    );
  }
  return payload;
}

function productPayload(product: RecommendedProduct): Record<string, unknown> {
  const payload: Record<string, unknown> = {
    name: product.name,
  };
  if (product.id.trim().length > 0) payload.id = product.id.trim();
  if (typeof product.price === 'number' && Number.isFinite(product.price)) {
    payload.price = product.price;
  }
  if (product.priceLabel && product.priceLabel.trim().length > 0) {
    payload.priceLabel = product.priceLabel.trim();
  }
  if (product.description && product.description.trim().length > 0) {
    payload.description = product.description.trim();
  }
  if (product.sellerName && product.sellerName.trim().length > 0) {
    payload.sellerName = product.sellerName.trim();
  }
  if (product.productUrl && product.productUrl.trim().length > 0) {
    payload.productUrl = product.productUrl.trim();
  }
  if (product.imageUrl && product.imageUrl.trim().length > 0) {
    payload.imageUrl = product.imageUrl.trim();
  }
  return payload;
}

export async function startPurchaseWorkflow(
  product: RecommendedProduct,
  signal?: AbortSignal,
): Promise<CheckoutWorkflowSession> {
  const session = await requestJson<CheckoutWorkflowSession>(
    '/workflow/start',
    {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        Accept: 'application/json',
      },
      body: JSON.stringify({ product: productPayload(product) }),
    },
    signal,
  );
  return assertWorkflowSession(session);
}

export async function advancePurchaseWorkflow(
  sessionId: string,
  signal?: AbortSignal,
): Promise<CheckoutWorkflowSession> {
  const session = await requestJson<CheckoutWorkflowSession>(
    `/workflow/${encodeURIComponent(sessionId)}/advance`,
    {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        Accept: 'application/json',
      },
      body: JSON.stringify({}),
    },
    signal,
  );
  return assertWorkflowSession(session);
}

export async function getPurchaseWorkflow(
  sessionId: string,
  signal?: AbortSignal,
): Promise<CheckoutWorkflowSession> {
  const session = await requestJson<CheckoutWorkflowSession>(
    `/workflow/${encodeURIComponent(sessionId)}`,
    {
      method: 'GET',
      headers: { Accept: 'application/json' },
    },
    signal,
  );
  return assertWorkflowSession(session);
}
