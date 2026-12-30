import type { ReactNode } from 'react';
import {
  Braces,
  CircleAlert,
  CircleCheckBig,
  FileJson,
  Info,
  RefreshCw,
  ShieldAlert,
  ShoppingBag,
} from 'lucide-react';
import type {
  CheckoutWorkflowOperation,
  CheckoutWorkflowProduct,
  CheckoutWorkflowSession,
  CheckoutWorkflowStage,
  CheckoutWorkflowSummary,
} from '../services/internalCheckoutApi';
import type { CheckoutWorkflowPhase } from '../hooks/useCheckoutWorkflow';
import type { RecommendedProduct } from '../types/agent';

export const INTERNAL_CHECKOUT_TITLE = 'روند بررسی خرید';
export const INTERNAL_CHECKOUT_SUBTITLE =
  'در حال بررسی مسیر ثبت سفارش و آماده‌سازی درخواست‌های خرید...';

const numberFormatter = new Intl.NumberFormat('fa-IR');

function pretty(value: unknown): string {
  try {
    return JSON.stringify(value, null, 2) ?? 'null';
  } catch {
    return String(value);
  }
}

function formatToman(value: number | null | undefined): string {
  if (typeof value !== 'number' || !Number.isFinite(value)) return 'نامشخص';
  return `${numberFormatter.format(value)} تومان`;
}

function methodTone(method: string): string {
  switch (method.toUpperCase()) {
    case 'GET':
      return 'border-emerald-200 bg-emerald-50 text-emerald-700';
    case 'POST':
      return 'border-orange-200 bg-orange-50 text-orange-700';
    case 'PUT':
    case 'PATCH':
      return 'border-amber-200 bg-amber-50 text-amber-800';
    case 'DELETE':
      return 'border-red-200 bg-red-50 text-red-700';
    default:
      return 'border-line bg-[#f7f7f7] text-muted';
  }
}

function executionModeLabel(mode: string): string {
  if (mode === 'mock') return 'حالت Mock (شبیه‌سازی محلی)';
  if (mode === 'preview_only') return 'فقط ساخت درخواست — اجرا نشد';
  return mode.replaceAll('_', ' ');
}

function executionModeTone(mode: string): string {
  if (mode === 'mock') return 'border-sky-200 bg-sky-50 text-sky-800';
  if (mode === 'preview_only') return 'border-amber-200 bg-amber-50 text-amber-900';
  return 'border-line bg-[#f7f7f7] text-muted';
}

function executionStatusLabel(status: string): string {
  switch (status) {
    case 'MOCK_RESULT':
      return 'نتیجهٔ شبیه‌سازی (Mock)';
    case 'MOCK_FAILURE':
      return 'خطای شبیه‌سازی (Mock)';
    case 'PREVIEW_ONLY':
      return 'پیش‌نمایش ساختار';
    case 'NOT_EXECUTED':
      return 'اجرا نشد';
    case 'LIVE_EXECUTION_DISABLED':
      return 'اجرای واقعی مسدود';
    case 'SKIPPED_MISSING_CREDENTIALS':
      return 'بدون اعتبارنامه — اجرا نشد';
    default:
      return status.replaceAll('_', ' ');
  }
}

function ModeBadge({ mode }: { mode: string }) {
  return (
    <span
      className={`inline-flex items-center rounded-full border px-2 py-0.5 text-[10px] font-semibold ${executionModeTone(mode)}`}
    >
      {executionModeLabel(mode)}
    </span>
  );
}

function EvidenceBadge({ label }: { label: string }) {
  return (
    <span
      dir="ltr"
      className="inline-flex items-center rounded-full border border-line bg-[#fafafa] px-2 py-0.5 text-[10px] font-medium text-muted"
    >
      {label}
    </span>
  );
}

function MethodBadge({ method }: { method: string }) {
  return (
    <span
      dir="ltr"
      className={`inline-flex shrink-0 items-center rounded-md border px-1.5 py-0.5 font-mono text-[10px] font-semibold ${methodTone(method)}`}
    >
      {method}
    </span>
  );
}

function JsonBlock({
  label,
  value,
  testId,
}: {
  label: string;
  value: unknown;
  testId?: string;
}) {
  return (
    <div className="mt-2.5">
      <p className="mb-1 text-[11px] font-medium text-muted">{label}</p>
      <pre
        dir="ltr"
        data-testid={testId}
        className="max-h-56 overflow-auto whitespace-pre-wrap break-words rounded-xl border border-line bg-[#fcfcfc] p-2.5 text-left font-mono text-[11px] leading-5 text-ink"
      >
        {pretty(value)}
      </pre>
    </div>
  );
}

function OperationCard({ operation }: { operation: CheckoutWorkflowOperation }) {
  const payloadJson =
    operation.preview.body !== null && operation.preview.body !== undefined
      ? operation.preview.body
      : operation.preview.query;

  const hasDifferentTemplate =
    Boolean(operation.registeredPath) &&
    operation.registeredPath !== operation.path;

  return (
    <article
      data-testid={`operation-card-${operation.key}`}
      className="rounded-2xl border border-line bg-white p-3 sm:p-3.5"
    >
      <div className="flex flex-wrap items-start justify-between gap-2">
        <div className="min-w-0">
          <h4 className="text-sm font-bold leading-6 text-ink">
            {operation.operationName}
          </h4>
          <p
            dir="ltr"
            className="mt-0.5 break-all text-left font-mono text-[10px] text-muted"
          >
            {operation.operationId}
          </p>
        </div>
        <div className="flex flex-wrap items-center gap-1.5">
          <ModeBadge mode={operation.executionMode} />
          <EvidenceBadge label={operation.evidence} />
        </div>
      </div>

      <div
        dir="ltr"
        className="mt-2.5 flex flex-wrap items-center gap-2 rounded-xl border border-line bg-[#fcfcfc] px-3 py-2 text-left"
      >
        <MethodBadge method={operation.method} />
        <code className="break-all font-mono text-[11px] font-semibold text-ink">
          {operation.path}
        </code>
      </div>
      {hasDifferentTemplate && (
        <p
          dir="ltr"
          className="mt-1 break-all text-left font-mono text-[10px] text-muted"
        >
          template: {operation.registeredPath}
        </p>
      )}

      <div className="mt-2.5 flex flex-wrap items-center gap-1.5 text-[10px]">
        <span
          dir="ltr"
          className="inline-flex items-center rounded-full border border-line bg-[#fafafa] px-2 py-0.5 font-medium text-muted"
        >
          {operation.executionStatus}
        </span>
        <span className="inline-flex items-center rounded-full border border-line bg-[#fafafa] px-2 py-0.5 font-medium text-muted">
          {executionStatusLabel(operation.executionStatus)}
        </span>
        {operation.realBasalamExecution ? (
          <span className="inline-flex items-center rounded-full border border-emerald-200 bg-emerald-50 px-2 py-0.5 font-semibold text-emerald-800">
            اجرای واقعی در باسلام ثبت شده
          </span>
        ) : (
          <span className="inline-flex items-center rounded-full border border-amber-200 bg-amber-50 px-2 py-0.5 font-semibold text-amber-900">
            اجرای واقعی در باسلام: انجام نشد
          </span>
        )}
        {operation.financialOperation && (
          <span className="inline-flex items-center rounded-full border border-red-200 bg-red-50 px-2 py-0.5 font-semibold text-red-800">
            پرداخت واقعی: تأیید نشده
          </span>
        )}
      </div>

      <p className="mt-2.5 rounded-xl border border-line bg-[#fcfcfc] px-3 py-2 text-xs leading-6 text-ink">
        {operation.executionNote}
      </p>

      <div className="mt-1">
        <JsonBlock
          label="JSON تولیدشده توسط بک‌اند (بدنه یا query درخواست)"
          value={payloadJson}
          testId={`operation-payload-${operation.key}`}
        />
      </div>

      <details className="group mt-2.5 rounded-xl border border-line bg-[#fcfcfc]">
        <summary className="flex cursor-pointer list-none items-center justify-between gap-2 px-3 py-2 text-[11px] font-semibold text-muted">
          <span>جزئیات کامل JSON و نتیجهٔ اجرا</span>
          <span className="text-brand transition-transform duration-200 group-open:rotate-180">
            ▾
          </span>
        </summary>
        <div className="border-t border-line px-3 pb-3 pt-2">
          <p className="text-[11px] leading-5 text-muted">
            {operation.preview.executionReason}
          </p>
          {operation.preview.wrapperBehavior && (
            <p className="mt-1 text-[11px] leading-5 text-muted">
              رفتار wrapper: {operation.preview.wrapperBehavior}
            </p>
          )}
          {operation.preview.payloadUncertainty && (
            <p className="mt-1 text-[11px] leading-5 text-amber-800">
              عدم قطعیت قرارداد: {operation.preview.payloadUncertainty}
            </p>
          )}
          <JsonBlock label="Preview کامل بک‌اند" value={operation.preview} />
          {operation.result && (
            <>
              <p className="mt-2 text-[11px] leading-5 text-muted">
                {operation.result.message}
              </p>
              <JsonBlock
                label="پاسخ خام شبیه‌سازی/اجرا (پاک‌سازی‌شده)"
                value={
                  operation.result.rawResponse ??
                  operation.result.parsedResponse
                }
              />
            </>
          )}
          {operation.limitations.length > 0 && (
            <ul className="mt-2 list-disc space-y-1 pr-4 text-[11px] leading-5 text-muted">
              {operation.limitations.map((limitation, index) => (
                <li key={`${index}-${limitation}`}>{limitation}</li>
              ))}
            </ul>
          )}
        </div>
      </details>
    </article>
  );
}

function stageStatusMeta(
  stage: CheckoutWorkflowStage,
  isRunning: boolean,
): { label: string; tone: string; icon: ReactNode } {
  if (isRunning) {
    return {
      label: 'در حال بررسی...',
      tone: 'border-brand/30 bg-brand-soft text-brand-strong',
      icon: <RefreshCw className="h-3 w-3 animate-spin" aria-hidden="true" />,
    };
  }
  if (stage.status === 'completed') {
    return {
      label: 'تکمیل شد',
      tone: 'border-emerald-200 bg-emerald-50 text-emerald-700',
      icon: <CircleCheckBig className="h-3 w-3" aria-hidden="true" />,
    };
  }
  if (stage.status === 'unverified') {
    return {
      label: 'نیازمند تأیید',
      tone: 'border-amber-200 bg-amber-50 text-amber-900',
      icon: <CircleAlert className="h-3 w-3" aria-hidden="true" />,
    };
  }
  return {
    label: 'در انتظار',
    tone: 'border-line bg-[#fafafa] text-muted',
    icon: null,
  };
}

function StageCard({
  stage,
  isRunning,
}: {
  stage: CheckoutWorkflowStage;
  isRunning: boolean;
}) {
  const meta = stageStatusMeta(stage, isRunning);
  const hasOperations = !isRunning && stage.operations.length > 0;

  return (
    <li
      data-testid={`workflow-stage-${stage.id}`}
      className="event-enter relative rounded-2xl border border-line bg-[#fcfcfc] p-3 sm:p-4"
    >
      <div className="flex items-start gap-3">
        <span
          className={`mt-0.5 flex h-7 w-7 shrink-0 items-center justify-center rounded-full border text-[11px] font-bold ${
            stage.status === 'unverified'
              ? 'border-amber-200 bg-amber-50 text-amber-900'
              : 'border-brand/20 bg-white text-brand'
          }`}
        >
          {stage.order}
        </span>
        <div className="min-w-0 flex-1">
          <div className="flex flex-wrap items-start justify-between gap-2">
            <div>
              <h3 className="text-sm font-bold leading-6 text-ink">
                {stage.title}
              </h3>
              <p className="mt-0.5 text-[11px] leading-5 text-muted">
                {stage.subtitle}
              </p>
            </div>
            <span
              className={`inline-flex items-center gap-1 rounded-full border px-2 py-0.5 text-[10px] font-semibold ${meta.tone}`}
            >
              {meta.icon}
              {meta.label}
            </span>
          </div>

          {isRunning ? (
            <p className="mt-3 flex items-center gap-2 rounded-xl border border-line bg-white px-3 py-2 text-xs leading-6 text-muted">
              <RefreshCw
                className="h-3.5 w-3.5 shrink-0 animate-spin text-brand"
                aria-hidden="true"
              />
              در حال انجام بررسی این مرحله توسط بک‌اند...
            </p>
          ) : (
            <>
              {stage.eventMessage && (
                <p className="mt-2 text-xs leading-6 text-ink">
                  {stage.eventMessage}
                </p>
              )}
              {stage.explanation && (
                <p className="mt-1 text-[11px] leading-6 text-muted">
                  {stage.explanation}
                </p>
              )}
              {stage.unresolvedNotice && (
                <div className="mt-2.5 flex items-start gap-2 rounded-xl border border-amber-200 bg-amber-50/80 px-3 py-2 text-xs font-semibold leading-6 text-amber-950">
                  <ShieldAlert
                    className="mt-0.5 h-4 w-4 shrink-0 text-amber-700"
                    aria-hidden="true"
                  />
                  <span>{stage.unresolvedNotice}</span>
                </div>
              )}
              {stage.limitations.length > 0 && (
                <ul className="mt-2 space-y-1 text-[11px] leading-5 text-muted">
                  {stage.limitations.map((limitation, index) => (
                    <li key={`${index}-${limitation}`} className="flex gap-1.5">
                      <span className="mt-2 h-1 w-1 shrink-0 rounded-full bg-[#c5c5c5]" />
                      <span>{limitation}</span>
                    </li>
                  ))}
                </ul>
              )}
              {hasOperations && (
                <div className="mt-3 space-y-2.5">
                  {stage.operations.map((operation) => (
                    <OperationCard key={operation.key} operation={operation} />
                  ))}
                </div>
              )}
            </>
          )}
        </div>
      </div>
    </li>
  );
}

function ProductSummary({
  product,
  fallbackProduct,
}: {
  product: CheckoutWorkflowProduct | null;
  fallbackProduct: RecommendedProduct;
}) {
  const name = product?.name ?? fallbackProduct.name;
  const idLabel = product
    ? String(product.productId)
    : fallbackProduct.id || 'نامشخص';
  const quantity = product?.quantity ?? 1;
  const variationLabel =
    product?.variationId != null
      ? String(product.variationId)
      : 'ندارد / تعیین‌نشده';
  const priceLabel = product
    ? formatToman(product.effectivePrice)
    : formatToman(fallbackProduct.price) !== 'نامشخص'
      ? formatToman(fallbackProduct.price)
      : fallbackProduct.priceLabel || 'نامشخص';

  return (
    <div className="mt-4 rounded-2xl border border-line bg-[#fcfcfc] p-3 sm:p-4">
      <div className="flex flex-wrap items-start justify-between gap-2">
        <div className="min-w-0">
          <p className="text-[11px] font-medium text-muted">محصول انتخاب‌شده</p>
          <h3 className="mt-0.5 text-sm font-bold leading-6 text-ink">
            {name}
          </h3>
        </div>
        <span className="inline-flex items-center gap-1.5 rounded-full border border-line bg-white px-2.5 py-1 text-[10px] font-medium text-muted">
          <ShoppingBag className="h-3.5 w-3.5 text-brand" aria-hidden="true" />
          تحلیل محصول
        </span>
      </div>

      <dl className="mt-3 grid grid-cols-2 gap-2 text-[11px] leading-5 sm:grid-cols-4">
        <div className="rounded-xl border border-line bg-white px-3 py-2">
          <dt className="text-muted">شناسه محصول</dt>
          <dd dir="ltr" className="mt-0.5 text-left font-mono font-semibold text-ink">
            {idLabel}
          </dd>
        </div>
        <div className="rounded-xl border border-line bg-white px-3 py-2">
          <dt className="text-muted">تعداد</dt>
          <dd className="mt-0.5 font-semibold text-ink">
            {numberFormatter.format(quantity)}
          </dd>
        </div>
        <div className="rounded-xl border border-line bg-white px-3 py-2">
          <dt className="text-muted">تنوع (variationId)</dt>
          <dd className="mt-0.5 font-semibold text-ink">{variationLabel}</dd>
        </div>
        <div className="rounded-xl border border-line bg-white px-3 py-2">
          <dt className="text-muted">قیمت مورد استفاده</dt>
          <dd className="mt-0.5 font-semibold text-ink">{priceLabel}</dd>
        </div>
      </dl>

      {(product?.sellerName ?? fallbackProduct.sellerName) && (
        <p className="mt-2 text-[11px] text-muted">
          فروشنده: {product?.sellerName ?? fallbackProduct.sellerName}
        </p>
      )}
      {product?.analysisNotes && product.analysisNotes.length > 0 && (
        <ul className="mt-2 space-y-1 text-[11px] leading-5 text-muted">
          {product.analysisNotes.map((note, index) => (
            <li key={`${index}-${note}`} className="flex gap-1.5">
              <Info className="mt-0.5 h-3.5 w-3.5 shrink-0 text-brand" aria-hidden="true" />
              <span>{note}</span>
            </li>
          ))}
        </ul>
      )}
      {!product && (
        <p className="mt-2 flex items-center gap-1.5 text-[11px] leading-5 text-muted">
          <RefreshCw className="h-3.5 w-3.5 animate-spin text-brand" aria-hidden="true" />
          در حال دریافت تحلیل محصول از بک‌اند...
        </p>
      )}
    </div>
  );
}

function FinalSummarySection({ summary }: { summary: CheckoutWorkflowSummary }) {
  return (
    <section
      data-testid="workflow-final-summary"
      className="fade-up mt-4 rounded-2xl border border-emerald-200 bg-emerald-50/40 p-4"
    >
      <div className="flex items-start gap-2.5">
        <span className="mt-0.5 flex h-8 w-8 shrink-0 items-center justify-center rounded-full bg-emerald-100 text-emerald-700">
          <CircleCheckBig className="h-4 w-4" aria-hidden="true" />
        </span>
        <div>
          <h3 className="text-sm font-bold leading-6 text-ink">
            {summary.title}
          </h3>
          <p className="mt-0.5 text-[11px] text-muted">
            جمع‌بندی نهایی بر اساس نتایج واقعی مراحل بررسی
          </p>
        </div>
      </div>

      <div className="mt-3 grid gap-3 sm:grid-cols-2">
        <div className="rounded-xl border border-line bg-white p-3">
          <p className="text-xs font-bold text-ink">یافته‌ها و قابلیت‌های پیاده‌سازی‌شده</p>
          <ul className="mt-2 space-y-1.5 text-[11px] leading-5 text-muted">
            {summary.achievements.map((item, index) => (
              <li key={`${index}-${item}`} className="flex gap-1.5">
                <span className="mt-2 h-1.5 w-1.5 shrink-0 rounded-full bg-emerald-500" />
                <span>{item}</span>
              </li>
            ))}
          </ul>
        </div>
        <div className="rounded-xl border border-line bg-white p-3">
          <p className="text-xs font-bold text-ink">محدودیت‌ها و بخش‌های تأییدنشده</p>
          <ul className="mt-2 space-y-1.5 text-[11px] leading-5 text-muted">
            {summary.limitations.map((item, index) => (
              <li key={`${index}-${item}`} className="flex gap-1.5">
                <span className="mt-2 h-1.5 w-1.5 shrink-0 rounded-full bg-amber-500" />
                <span>{item}</span>
              </li>
            ))}
          </ul>
        </div>
      </div>

      <div className="mt-3 flex flex-wrap gap-1.5 text-[10px]">
        <span className="rounded-full border border-line bg-white px-2.5 py-1 font-medium text-muted">
          مراحل تکمیل‌شده: {numberFormatter.format(summary.counts.stagesCompleted)} از{' '}
          {numberFormatter.format(summary.counts.stagesTotal)}
        </span>
        <span className="rounded-full border border-line bg-white px-2.5 py-1 font-medium text-muted">
          نتیجهٔ Mock: {numberFormatter.format(summary.counts.mockExecutions)}
        </span>
        <span className="rounded-full border border-line bg-white px-2.5 py-1 font-medium text-muted">
          فقط پیش‌نمایش: {numberFormatter.format(summary.counts.previewOnlyOperations)}
        </span>
        <span className="rounded-full border border-amber-200 bg-amber-50 px-2.5 py-1 font-semibold text-amber-900">
          درخواست واقعی به باسلام: {numberFormatter.format(summary.counts.realBasalamRequests)}
        </span>
      </div>

      <p className="mt-3 rounded-xl border border-brand/20 bg-brand-soft px-3 py-3 text-xs font-semibold leading-7 text-ink">
        {summary.finalMessage}
      </p>

      <details className="mt-2.5 rounded-xl border border-line bg-white">
        <summary className="flex cursor-pointer list-none items-center justify-between px-3 py-2 text-[11px] font-semibold text-muted">
          <span>جزئیات فنی جمع‌بندی نهایی</span>
          <span className="text-brand">▾</span>
        </summary>
        <div className="border-t border-line p-3">
          <div className="flex flex-wrap gap-1.5 text-[10px] text-muted">
            <span className="rounded border border-line bg-[#fafafa] px-2 py-0.5">
              realPurchaseCompleted: {String(summary.realPurchaseCompleted)}
            </span>
            <span className="rounded border border-line bg-[#fafafa] px-2 py-0.5">
              realPaymentConfirmed: {String(summary.realPaymentConfirmed)}
            </span>
            <span className="rounded border border-line bg-[#fafafa] px-2 py-0.5">
              liveExecutions: {numberFormatter.format(summary.counts.liveExecutions)}
            </span>
          </div>
          {summary.unresolvedTransitions.length > 0 && (
            <div className="mt-2 flex flex-wrap gap-1.5">
              {summary.unresolvedTransitions.map((transition) => (
                <code
                  key={transition}
                  dir="ltr"
                  className="rounded border border-amber-200 bg-amber-50 px-2 py-0.5 font-mono text-[10px] text-amber-900"
                >
                  {transition}
                </code>
              ))}
            </div>
          )}
        </div>
      </details>
    </section>
  );
}

export type InternalCheckoutSectionProps = {
  product: RecommendedProduct;
  session: CheckoutWorkflowSession | null;
  phase: CheckoutWorkflowPhase;
  error: string | null;
};

export default function InternalCheckoutSection({
  product,
  session,
  phase,
  error,
}: InternalCheckoutSectionProps) {
  const title = session?.title ?? INTERNAL_CHECKOUT_TITLE;
  const subtitle = session?.subtitle ?? INTERNAL_CHECKOUT_SUBTITLE;
  const running = phase === 'starting' || phase === 'running';

  const visibleStages = session
    ? session.stages.filter(
        (stage) =>
          stage.status !== 'pending' || stage.id === session.nextStageId,
      )
    : [];

  const phaseLabel =
    phase === 'completed'
      ? 'بررسی کامل شد'
      : phase === 'error'
        ? 'بررسی متوقف شد'
        : 'در حال بررسی...';

  return (
    <section
      aria-label={INTERNAL_CHECKOUT_TITLE}
      dir="rtl"
      className="fade-up w-full"
    >
      <div className="rounded-2xl border border-line bg-white px-4 py-4 shadow-[0_2px_12px_rgba(17,17,17,0.03)] sm:px-5">
        <header className="flex flex-col gap-3 sm:flex-row sm:items-start sm:justify-between">
          <div className="flex items-start gap-3">
            <span className="mt-0.5 flex h-9 w-9 shrink-0 items-center justify-center rounded-full bg-brand-soft text-brand">
              <Braces className="h-4 w-4" aria-hidden="true" />
            </span>
            <div>
              <h2 className="text-base font-bold leading-7 text-ink sm:text-lg">
                {title}
              </h2>
              <p className="mt-1 text-xs leading-6 text-muted sm:text-sm">
                {subtitle}
              </p>
            </div>
          </div>
          <span
            role="status"
            aria-live="polite"
            className={`inline-flex shrink-0 items-center gap-1.5 self-start rounded-full border px-3 py-1 text-[11px] font-semibold ${
              phase === 'completed'
                ? 'border-emerald-200 bg-emerald-50 text-emerald-700'
                : phase === 'error'
                  ? 'border-red-200 bg-red-50 text-red-700'
                  : 'border-brand/20 bg-brand-soft text-brand-strong'
            }`}
          >
            {running && (
              <RefreshCw className="h-3.5 w-3.5 animate-spin" aria-hidden="true" />
            )}
            {phaseLabel}
          </span>
        </header>

        <ProductSummary
          product={session?.product ?? null}
          fallbackProduct={product}
        />

        {phase === 'starting' && (
          <div
            role="status"
            aria-live="polite"
            className="mt-3 flex items-center gap-2 rounded-xl border border-line bg-[#fcfcfc] px-3 py-2.5 text-xs text-muted"
          >
            <RefreshCw className="h-3.5 w-3.5 animate-spin text-brand" aria-hidden="true" />
            در حال شروع جلسهٔ بررسی خرید و ساخت درخواست‌های بک‌اند...
          </div>
        )}

        {phase === 'error' && error && (
          <div
            role="alert"
            className="mt-3 flex items-start gap-2 rounded-xl border border-red-200 bg-red-50/70 px-3 py-2.5 text-xs leading-6 text-red-800"
          >
            <CircleAlert className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
            <span>{error}</span>
          </div>
        )}

        {visibleStages.length > 0 && (
          <ol className="mt-4 space-y-3" aria-label="مراحل بررسی خرید">
            {visibleStages.map((stage) => (
              <StageCard
                key={stage.id}
                stage={stage}
                isRunning={
                  running &&
                  stage.status === 'pending' &&
                  session?.nextStageId === stage.id
                }
              />
            ))}
          </ol>
        )}

        {session?.summary && <FinalSummarySection summary={session.summary} />}

        <details className="mt-3 rounded-xl border border-line bg-[#fcfcfc]">
          <summary className="flex cursor-pointer list-none items-center justify-between gap-2 px-3 py-2 text-[11px] font-semibold text-muted">
            <span className="flex items-center gap-1.5">
              <FileJson className="h-3.5 w-3.5 text-brand" aria-hidden="true" />
              دادهٔ کامل جلسهٔ بررسی (پاسخ بک‌اند)
            </span>
            <span className="text-brand">▾</span>
          </summary>
          <div className="border-t border-line p-3">
            <JsonBlock
              label="Session JSON"
              value={session ?? { phase, product }}
              testId="workflow-session-json"
            />
          </div>
        </details>
      </div>
    </section>
  );
}
