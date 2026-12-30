import { SearchX } from 'lucide-react';
import type { RecommendedProduct } from '../types/agent';
import ProductCard from './ProductCard';

type ProductGridProps = {
  products: RecommendedProduct[];
  query: string;
  purchaseNotices: Record<string, string>;
  onPurchase: (product: RecommendedProduct) => void;
};

export default function ProductGrid({
  products,
  query,
  purchaseNotices,
  onPurchase,
}: ProductGridProps) {
  if (products.length === 0) {
    return (
      <section
        aria-label="پیشنهادهای محصولات"
        className="fade-up flex w-full flex-col items-center"
      >
        <div className="flex w-full max-w-[720px] flex-col items-center rounded-2xl border border-line bg-white px-6 py-10 text-center">
          <span className="mb-4 flex h-12 w-12 items-center justify-center rounded-full bg-[#fafafa] text-muted">
            <SearchX className="h-6 w-6" aria-hidden="true" />
          </span>
          <h2 className="text-base font-bold text-ink">
            محصول مناسبی پیدا نشد
          </h2>
          <p className="mt-2 max-w-md text-sm leading-6 text-muted">
            عبارت درخواستت را کمی تغییر بده و دوباره امتحان کن.
          </p>
        </div>
      </section>
    );
  }

  const gridColumns =
    products.length >= 3
      ? 'grid-cols-1 sm:grid-cols-2 lg:grid-cols-3'
      : products.length === 2
        ? 'mx-auto max-w-3xl grid-cols-1 sm:grid-cols-2'
        : 'mx-auto max-w-sm grid-cols-1';

  return (
    <section
      aria-label="پیشنهادهای محصولات"
      className="fade-up flex w-full flex-col items-center"
    >
      <div className="mb-5 flex w-full max-w-[720px] flex-col items-center text-center">
        <h2 className="text-xl font-extrabold text-ink sm:text-2xl">
          پیشنهادهای ایجنت برای تو
        </h2>
        {query && (
          <p className="mt-1.5 line-clamp-1 max-w-full text-sm text-muted">
            برای درخواست «{query}»
          </p>
        )}
      </div>

      <div className={`grid w-full gap-4 sm:gap-5 ${gridColumns}`}>
        {products.map((product, index) => (
          <ProductCard
            key={product.id}
            product={product}
            index={index}
            purchaseMessage={purchaseNotices[product.id] ?? null}
            onPurchase={onPurchase}
          />
        ))}
      </div>
    </section>
  );
}
