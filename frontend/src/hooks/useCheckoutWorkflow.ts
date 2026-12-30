import { useCallback, useEffect, useRef, useState } from 'react';
import {
  advancePurchaseWorkflow,
  startPurchaseWorkflow,
  type CheckoutWorkflowSession,
} from '../services/internalCheckoutApi';
import type { RecommendedProduct } from '../types/agent';

export type CheckoutWorkflowPhase =
  | 'idle'
  | 'starting'
  | 'running'
  | 'completed'
  | 'error';

export type CheckoutWorkflowState = {
  runId: number;
  product: RecommendedProduct | null;
  session: CheckoutWorkflowSession | null;
  phase: CheckoutWorkflowPhase;
  error: string | null;
};

const INITIAL_STATE: CheckoutWorkflowState = {
  runId: 0,
  product: null,
  session: null,
  phase: 'idle',
  error: null,
};

/**
 * Purchase-triggered orchestration only. No request is sent on mount; every call
 * starts from an explicit onClick event in the purchase button.
 */
export function useCheckoutWorkflow() {
  const [state, setState] = useState<CheckoutWorkflowState>(INITIAL_STATE);
  const abortRef = useRef<AbortController | null>(null);
  const runIdRef = useRef(0);

  useEffect(
    () => () => {
      abortRef.current?.abort();
    },
    [],
  );

  const start = useCallback((product: RecommendedProduct) => {
    abortRef.current?.abort();
    const controller = new AbortController();
    abortRef.current = controller;
    const runId = ++runIdRef.current;

    setState({
      runId,
      product,
      session: null,
      phase: 'starting',
      error: null,
    });

    async function runWorkflow() {
      try {
        let session = await startPurchaseWorkflow(product, controller.signal);
        if (runIdRef.current !== runId || controller.signal.aborted) return;

        setState({
          runId,
          product,
          session,
          phase: session.completed ? 'completed' : 'running',
          error: null,
        });

        while (
          !session.completed &&
          session.nextStageId &&
          !controller.signal.aborted
        ) {
          session = await advancePurchaseWorkflow(
            session.sessionId,
            controller.signal,
          );
          if (runIdRef.current !== runId || controller.signal.aborted) return;

          setState({
            runId,
            product,
            session,
            phase: session.completed ? 'completed' : 'running',
            error: null,
          });
        }
      } catch (caught) {
        if (
          controller.signal.aborted ||
          runIdRef.current !== runId ||
          (caught instanceof DOMException && caught.name === 'AbortError')
        ) {
          return;
        }
        const message =
          caught instanceof Error && caught.message.trim().length > 0
            ? caught.message
            : 'بررسی خرید با خطا متوقف شد.';
        setState({
          runId,
          product,
          session: null,
          phase: 'error',
          error: message,
        });
      } finally {
        if (abortRef.current === controller) {
          abortRef.current = null;
        }
      }
    }

    void runWorkflow();
  }, []);

  return { ...state, start };
}
