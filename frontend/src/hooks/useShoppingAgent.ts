import { useCallback, useEffect, useRef, useState } from 'react';
import { getAgentMode, submitShoppingRequest } from '../services/agentApi';
import {
  PURCHASE_AVAILABLE,
  purchaseProduct,
} from '../services/purchaseApi';
import type {
  AgentEvent,
  AgentStatus,
  RecommendedProduct,
} from '../types/agent';

export function useShoppingAgent() {
  const [query, setQuery] = useState('');
  const [submittedQuery, setSubmittedQuery] = useState('');
  const [status, setStatus] = useState<AgentStatus>('idle');
  const [events, setEvents] = useState<AgentEvent[]>([]);
  const [products, setProducts] = useState<RecommendedProduct[]>([]);
  const [error, setError] = useState<string | null>(null);
  const [historyOpen, setHistoryOpen] = useState(false);
  const [purchaseNotices, setPurchaseNotices] = useState<
    Record<string, string>
  >({});
  const [mode] = useState(() => getAgentMode());

  const abortRef = useRef<AbortController | null>(null);
  const requestIdRef = useRef(0);
  const inFlightRef = useRef(false);

  useEffect(() => {
    return () => {
      abortRef.current?.abort();
      requestIdRef.current += 1;
    };
  }, []);

  const submit = useCallback(
    async (rawQuery?: string) => {
      const text = rawQuery ?? query;
      if (text.trim().length === 0 || inFlightRef.current) {
        return;
      }

      abortRef.current?.abort();
      const controller = new AbortController();
      abortRef.current = controller;
      const requestId = ++requestIdRef.current;
      inFlightRef.current = true;

      setSubmittedQuery(text);
      setStatus('loading');
      setEvents([]);
      setProducts([]);
      setError(null);
      setHistoryOpen(false);
      setPurchaseNotices({});

      try {
        const response = await submitShoppingRequest(text, {
          signal: controller.signal,
          onEvent: (event) => {
            if (requestIdRef.current !== requestId) {
              return;
            }
            setEvents((previous) => {
              const existingIndex = previous.findIndex(
                (item) => item.id === event.id,
              );
              if (existingIndex === -1) {
                return [...previous, event];
              }
              const next = [...previous];
              next[existingIndex] = event;
              return next;
            });
          },
        });

        if (requestIdRef.current !== requestId) {
          return;
        }

        setProducts(response.products);
        if (response.events.length > 0) {
          setEvents(response.events);
        }
        setStatus('completed');
      } catch (caught) {
        if (requestIdRef.current !== requestId) {
          return;
        }
        if (caught instanceof DOMException && caught.name === 'AbortError') {
          return;
        }

        const message =
          caught instanceof Error && caught.message.trim().length > 0
            ? caught.message
            : 'درخواست با خطا مواجه شد. لطفاً دوباره تلاش کن.';
        setError(message);
        setStatus('failed');
        setEvents((previous) => {
          if (previous.some((event) => event.status === 'failed')) {
            return previous;
          }
          const failedEvent: AgentEvent = {
            id: `client-error-${requestId}`,
            type: 'request_failed',
            message: 'پردازش درخواست با خطا مواجه شد.',
            timestamp: new Date().toISOString(),
            status: 'failed',
          };
          return [...previous, failedEvent];
        });
      } finally {
        if (requestIdRef.current === requestId) {
          inFlightRef.current = false;
        }
      }
    },
    [query],
  );

  const requestPurchase = useCallback(async (product: RecommendedProduct) => {
    const result = await purchaseProduct(product);
    setPurchaseNotices((previous) => ({
      ...previous,
      [result.productId]: result.message,
    }));
  }, []);

  return {
    query,
    setQuery,
    submittedQuery,
    status,
    events,
    products,
    error,
    historyOpen,
    setHistoryOpen,
    purchaseAvailable: PURCHASE_AVAILABLE,
    purchaseNotices,
    requestPurchase,
    submit,
    mode,
  };
}
