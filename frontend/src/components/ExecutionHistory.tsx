import { ChevronDown, History } from 'lucide-react';
import type { AgentEvent } from '../types/agent';
import AgentTimeline from './AgentTimeline';

type ExecutionHistoryProps = {
  events: AgentEvent[];
  open: boolean;
  onToggle: () => void;
};

export default function ExecutionHistory({
  events,
  open,
  onToggle,
}: ExecutionHistoryProps) {
  if (events.length === 0) {
    return null;
  }

  return (
    <section
      aria-label="تاریخچهٔ اجرای ایجنت"
      className="fade-up mt-8 flex w-full max-w-[720px] flex-col items-center"
    >
      <button
        type="button"
        onClick={onToggle}
        aria-expanded={open}
        aria-controls="agent-execution-history"
        className="group inline-flex items-center gap-2 rounded-full border border-line bg-white px-4 py-2 text-sm font-medium text-muted transition-colors duration-200 hover:border-brand/40 hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-brand focus-visible:ring-offset-2"
      >
        <History className="h-4 w-4 text-brand" aria-hidden="true" />
        <span>
          {open
            ? 'بستن مراحل بررسی توسط ایجنت'
            : 'مشاهده مراحل بررسی توسط ایجنت'}
        </span>
        <ChevronDown
          className={`h-4 w-4 transition-transform duration-300 ${
            open ? 'rotate-180' : ''
          }`}
          aria-hidden="true"
        />
      </button>

      <div
        id="agent-execution-history"
        aria-hidden={!open}
        className={`grid w-full transition-all duration-300 ease-out ${
          open ? 'grid-rows-[1fr] opacity-100' : 'grid-rows-[0fr] opacity-0'
        }`}
      >
        <div className="min-h-0 overflow-hidden">
          <div className="mt-4 rounded-2xl border border-line bg-[#fcfcfc] px-4 py-4 sm:px-5">
            <p className="mb-3 text-xs text-muted">
              رویدادهای قابل مشاهدهٔ اجرای ایجنت به ترتیب زمانی
            </p>
            <AgentTimeline events={events} variant="history" />
          </div>
        </div>
      </div>
    </section>
  );
}
