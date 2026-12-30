import { Activity } from 'lucide-react';
import type { AgentEvent } from '../types/agent';
import AgentTimeline from './AgentTimeline';

type AgentActivityProps = {
  events: AgentEvent[];
};

export default function AgentActivity({ events }: AgentActivityProps) {
  return (
    <section
      aria-label="فعالیت ایجنت"
      className="fade-up w-full max-w-[720px] rounded-2xl border border-line bg-white px-4 py-4 shadow-[0_2px_12px_rgba(17,17,17,0.03)] sm:px-5"
    >
      <div className="mb-3 flex items-center justify-between gap-3">
        <div className="flex items-center gap-2">
          <span className="flex h-7 w-7 items-center justify-center rounded-full bg-brand-soft text-brand">
            <Activity className="h-4 w-4" aria-hidden="true" />
          </span>
          <h2 className="text-sm font-semibold text-ink">فعالیت ایجنت</h2>
        </div>
        <span className="flex items-center gap-1.5 text-xs text-muted">
          <span className="h-1.5 w-1.5 animate-pulse rounded-full bg-brand" aria-hidden="true" />
          در حال اجرا
        </span>
      </div>

      <div aria-live="polite" aria-atomic="false">
        <AgentTimeline events={events} variant="live" />
      </div>
    </section>
  );
}
