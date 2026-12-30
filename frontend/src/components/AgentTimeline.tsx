import { Check, Loader2, X } from 'lucide-react';
import type { AgentEvent } from '../types/agent';
import { formatEventDateTime, formatEventTime } from '../utils/format';

type AgentTimelineProps = {
  events: AgentEvent[];
  variant?: 'live' | 'history';
};

const statusLabels: Record<AgentEvent['status'], string> = {
  running: 'در حال انجام',
  completed: 'انجام شد',
  failed: 'ناموفق',
};

export default function AgentTimeline({
  events,
  variant = 'live',
}: AgentTimelineProps) {
  if (events.length === 0) {
    return (
      <p className="flex items-center gap-2 py-1 text-sm text-muted">
        <Loader2 className="h-4 w-4 animate-spin text-brand" aria-hidden="true" />
        در حال شروع بررسی درخواست...
      </p>
    );
  }

  return (
    <ol className="space-y-2.5" aria-label="رویدادهای اجرای ایجنت">
      {events.map((event) => {
        const isRunning = event.status === 'running';
        const isFailed = event.status === 'failed';
        const isCompleted = event.status === 'completed';

        return (
          <li
            key={event.id}
            className={`event-enter flex items-start gap-2.5 text-sm ${
              isRunning
                ? 'text-ink'
                : isFailed
                  ? 'text-red-700'
                  : 'text-muted'
            }`}
          >
            <span
              className={`mt-0.5 flex h-5 w-5 shrink-0 items-center justify-center rounded-full border ${
                isRunning
                  ? 'border-brand/40 bg-brand-soft'
                  : isFailed
                    ? 'border-red-200 bg-red-50'
                    : 'border-line bg-[#fafafa]'
              }`}
              aria-hidden="true"
            >
              {isRunning && (
                <Loader2 className="h-3 w-3 animate-spin text-brand" />
              )}
              {isFailed && <X className="h-3 w-3 text-red-600" />}
              {isCompleted && <Check className="h-3 w-3 text-[#9a9a9a]" />}
            </span>

            <span className="min-w-0 flex-1 leading-6">
              <span className={isRunning ? 'font-medium text-ink' : undefined}>
                {event.message}
              </span>
              {isRunning && (
                <span
                  className="ms-1.5 inline-block h-1.5 w-1.5 animate-pulse rounded-full bg-brand align-middle"
                  aria-hidden="true"
                />
              )}
              <span className="sr-only"> — {statusLabels[event.status]}</span>
            </span>

            {variant === 'history' && (
              <time
                dateTime={event.timestamp}
                title={formatEventDateTime(event.timestamp)}
                className="mt-0.5 shrink-0 text-[11px] tabular-nums text-[#a3a3a3]"
                dir="ltr"
              >
                {formatEventTime(event.timestamp)}
              </time>
            )}
          </li>
        );
      })}
    </ol>
  );
}
