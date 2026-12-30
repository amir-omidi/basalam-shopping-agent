export type AgentEventStatus = 'running' | 'completed' | 'failed';

/**
 * Observable Agent execution event.
 * This contract is intentionally independent from the Java Agent internals
 * (no prompts, tool schemas, LLM providers, or chain-of-thought).
 */
export type AgentEvent = {
  id: string;
  type: string;
  message: string;
  timestamp: string;
  status: AgentEventStatus;
  metadata?: Record<string, unknown>;
};

export type RecommendedProduct = {
  id: string;
  name: string;
  description?: string;
  /** Numeric amount in Toman when `priceLabel` is not provided. */
  price?: number;
  /** Pre-formatted, localized price label (preferred when present). */
  priceLabel?: string;
  imageUrl?: string;
  /** Direct Basalam product URL. Never constructed or guessed by the frontend. */
  productUrl: string;
  sellerName?: string;
};

export type ShoppingResponse = {
  products: RecommendedProduct[];
  events: AgentEvent[];
};

export type AgentStatus = 'idle' | 'loading' | 'completed' | 'failed';

export type AgentMode = 'mock' | 'real';
