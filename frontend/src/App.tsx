import { AlertCircle, FlaskConical } from 'lucide-react';
import { useEffect, useRef } from 'react';
import AgentActivity from './components/AgentActivity';
import ExecutionHistory from './components/ExecutionHistory';
import InternalCheckoutSection from './components/InternalCheckoutSection';
import ProductGrid from './components/ProductGrid';
import SearchBar from './components/SearchBar';
import { useCheckoutWorkflow } from './hooks/useCheckoutWorkflow';
import { useShoppingAgent } from './hooks/useShoppingAgent';

function RecommendationSkeleton() {
  return (
    <div
      className="w-full"
      aria-hidden="true"
    >
      <div className="mx-auto mb-5 h-6 w-48 animate-pulse rounded-full bg-[#f3f3f3]" />
      <div className="grid w-full grid-cols-1 gap-4 sm:grid-cols-2 sm:gap-5 lg:grid-cols-3">
        {[0, 1, 2].map((item) => (
          <div
            key={item}
            className="overflow-hidden rounded-2xl border border-line bg-white"
          >
            <div className="aspect-[4/3] w-full animate-pulse bg-[#f7f7f7]" />
            <div className="space-y-3 p-4 sm:p-5">
              <div className="h-4 w-4/5 animate-pulse rounded bg-[#f1f1f1]" />
              <div className="h-4 w-3/5 animate-pulse rounded bg-[#f1f1f1]" />
              <div className="h-5 w-1/3 animate-pulse rounded bg-[#f1f1f1]" />
              <div className="h-3 w-full animate-pulse rounded bg-[#f7f7f7]" />
              <div className="h-3 w-2/3 animate-pulse rounded bg-[#f7f7f7]" />
            </div>
          </div>
        ))}
      </div>
      <span className="sr-only">ایجنت در حال آماده‌سازی پیشنهادهاست</span>
    </div>
  );
}

export default function App() {
  const {
    query,
    setQuery,
    submittedQuery,
    status,
    events,
    products,
    error,
    historyOpen,
    setHistoryOpen,
    submit,
    mode,
  } = useShoppingAgent();
  const checkoutWorkflow = useCheckoutWorkflow();
  const checkoutSectionRef = useRef<HTMLDivElement | null>(null);

  useEffect(() => {
    if (checkoutWorkflow.runId === 0) return;
    checkoutSectionRef.current?.scrollIntoView?.({
      behavior: 'smooth',
      block: 'start',
    });
  }, [checkoutWorkflow.runId]);

  const hasSubmitted = status !== 'idle';
  const isMock = mode === 'mock';
  const showHistory =
    (status === 'completed' || status === 'failed') && events.length > 0;

  return (
    <div className="min-h-dvh bg-white text-ink">
      <main
        className={`mx-auto flex w-full max-w-6xl flex-col items-center px-4 pb-16 transition-all duration-500 sm:px-6 ${
          hasSubmitted
            ? 'pt-8 sm:pt-10'
            : 'pt-[18vh] sm:pt-[22vh]'
        }`}
      >
        <header
          className={`flex flex-col items-center transition-all duration-500 ${
            hasSubmitted ? 'mb-5' : 'mb-7'
          }`}
        >
          <img
            src="/Baasalaam.png"
            alt="باسلام"
            width={300}
            height={300}
            className={`object-contain transition-all duration-500 ${
              hasSubmitted
                ? 'h-14 w-14 sm:h-16 sm:w-16'
                : 'h-32 w-32 sm:h-40 sm:w-40'
            }`}
          />
        </header>

        <SearchBar
          value={query}
          onChange={setQuery}
          onSubmit={() => {
            void submit();
          }}
          isLoading={status === 'loading'}
          compact={hasSubmitted}
        />

        {hasSubmitted && isMock && (
          <div className="fade-up mt-4 flex items-center gap-1.5 rounded-full border border-brand/20 bg-brand-soft px-3 py-1 text-xs font-medium text-brand-strong">
            <FlaskConical className="h-3.5 w-3.5" aria-hidden="true" />
            حالت نمایشی — نتایج نمونه هستند
          </div>
        )}

        {status === 'loading' && (
          <div className="mt-6 flex w-full flex-col items-center gap-8">
            <AgentActivity events={events} />
            <RecommendationSkeleton />
          </div>
        )}

        {status === 'failed' && (
          <div className="fade-up mt-6 flex w-full max-w-[720px] flex-col items-center">
            <div
              role="alert"
              className="flex w-full items-start gap-3 rounded-2xl border border-red-200 bg-red-50/60 px-4 py-3.5 text-sm leading-6 text-red-800"
            >
              <AlertCircle className="mt-0.5 h-5 w-5 shrink-0" aria-hidden="true" />
              <div>
                <p className="font-semibold">درخواست انجام نشد</p>
                <p className="mt-0.5">
                  {error ?? 'درخواست با خطا مواجه شد. لطفاً دوباره تلاش کن.'}
                </p>
              </div>
            </div>
          </div>
        )}

        {status === 'completed' && (
          <div className="mt-8 flex w-full flex-col items-center">
            <ProductGrid
              products={products}
              query={submittedQuery}
              onPurchase={(product) => {
                checkoutWorkflow.start(product);
              }}
            />
          </div>
        )}

        {showHistory && (
          <ExecutionHistory
            events={events}
            open={historyOpen}
            onToggle={() => setHistoryOpen((previous) => !previous)}
          />
        )}

        {checkoutWorkflow.product && (
          <div ref={checkoutSectionRef} className="mt-8 w-full max-w-[980px]">
            <InternalCheckoutSection
              product={checkoutWorkflow.product}
              session={checkoutWorkflow.session}
              phase={checkoutWorkflow.phase}
              error={checkoutWorkflow.error}
            />
          </div>
        )}
      </main>
    </div>
  );
}
