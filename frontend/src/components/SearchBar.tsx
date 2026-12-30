import type { FormEvent } from 'react';
import { ArrowLeft, Loader2, Search } from 'lucide-react';

type SearchBarProps = {
  value: string;
  onChange: (value: string) => void;
  onSubmit: () => void;
  isLoading: boolean;
  compact?: boolean;
};

export default function SearchBar({
  value,
  onChange,
  onSubmit,
  isLoading,
  compact = false,
}: SearchBarProps) {
  function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    onSubmit();
  }

  const canSubmit = value.trim().length > 0 && !isLoading;

  return (
    <form
      onSubmit={handleSubmit}
      className="w-full max-w-[720px]"
      role="search"
      aria-label="جست‌وجوی درخواست خرید"
    >
      <div className="group relative w-full">
        <Search
          aria-hidden="true"
          className={`pointer-events-none absolute start-4 top-1/2 -translate-y-1/2 text-[#a0a0a0] transition-colors duration-200 group-focus-within:text-brand ${
            compact ? 'h-[18px] w-[18px]' : 'h-5 w-5'
          }`}
        />
        <input
          type="text"
          value={value}
          onChange={(event) => onChange(event.target.value)}
          placeholder="چی برات پیدا کنم؟"
          aria-label="درخواست خرید خود را بنویسید"
          autoComplete="off"
          autoCorrect="off"
          spellCheck={false}
          enterKeyHint="search"
          dir="rtl"
          className={`w-full rounded-2xl border border-line bg-white text-ink placeholder:text-[#9a9a9a] shadow-[0_2px_12px_rgba(17,17,17,0.04)] transition-all duration-200 hover:border-[#dcdcdc] focus:border-brand focus:outline-none focus:ring-4 focus:ring-brand/15 ${
            compact
              ? 'py-3.5 ps-12 pe-16 text-base leading-7'
              : 'py-4 ps-12 pe-16 text-base leading-7 sm:py-5 sm:text-lg'
          }`}
        />
        <button
          type="submit"
          disabled={!canSubmit}
          aria-label={isLoading ? 'در حال پردازش درخواست' : 'ارسال درخواست'}
          className={`absolute end-2 top-1/2 flex -translate-y-1/2 items-center justify-center rounded-xl bg-brand text-white shadow-[0_4px_12px_rgba(255,92,53,0.25)] transition-all duration-200 hover:bg-brand-strong active:scale-95 disabled:cursor-not-allowed disabled:bg-[#f1f1f1] disabled:text-[#b5b5b5] disabled:shadow-none focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-brand focus-visible:ring-offset-2 ${
            compact ? 'h-10 w-10' : 'h-11 w-11'
          }`}
        >
          {isLoading ? (
            <Loader2 className="h-5 w-5 animate-spin" aria-hidden="true" />
          ) : (
            // Arrow pointing left is the "forward" direction in RTL.
            <ArrowLeft className="h-5 w-5" aria-hidden="true" />
          )}
        </button>
      </div>
    </form>
  );
}
