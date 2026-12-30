import { useEffect, useId, useState } from 'react';
import { ExternalLink, ImageOff, Info, ShoppingBag, Store } from 'lucide-react';
import type { RecommendedProduct } from '../types/agent';
import { formatPrice, isBasalamProductUrl } from '../utils/format';

type ProductCardProps = {
  product: RecommendedProduct;
  index: number;
  purchaseMessage: string | null;
  onPurchase: (product: RecommendedProduct) => void;
};

export default function ProductCard({
  product,
  index,
  purchaseMessage,
  onPurchase,
}: ProductCardProps) {
  const [imageFailed, setImageFailed] = useState(false);
  const purchaseStatusId = useId();

  useEffect(() => {
    setImageFailed(false);
  }, [product.imageUrl]);

  const showImage = Boolean(product.imageUrl) && !imageFailed;
  const hasValidLink = isBasalamProductUrl(product.productUrl);
  const priceText = formatPrice(product);

  return (
    <article
      className="card-enter group flex h-full flex-col overflow-hidden rounded-2xl border border-line bg-white shadow-[0_1px_2px_rgba(17,17,17,0.03)] transition-all duration-300 hover:-translate-y-0.5 hover:border-brand/35 hover:shadow-[0_10px_28px_rgba(17,17,17,0.07)]"
      style={{ animationDelay: `${index * 70}ms` }}
    >
      <div className="relative aspect-[4/3] w-full overflow-hidden bg-[#fafafa]">
        {showImage ? (
          <img
            src={product.imageUrl}
            alt={product.name}
            loading="lazy"
            decoding="async"
            onError={() => setImageFailed(true)}
            className="h-full w-full object-contain p-3 transition-transform duration-300 group-hover:scale-[1.02]"
          />
        ) : (
          <div
            className="flex h-full w-full flex-col items-center justify-center gap-2 text-[#b5b5b5]"
            aria-label="تصویر محصول موجود نیست"
          >
            <ImageOff className="h-8 w-8" aria-hidden="true" />
            <span className="text-xs text-muted">بدون تصویر</span>
          </div>
        )}
      </div>

      <div className="flex flex-1 flex-col gap-2 p-4 sm:p-5">
        <h3 className="line-clamp-2 text-base font-bold leading-7 text-ink">
          {product.name}
        </h3>

        {priceText ? (
          <p className="text-lg font-extrabold leading-7 text-ink">
            {priceText}
          </p>
        ) : (
          <p className="text-sm text-muted">قیمت نامشخص</p>
        )}

        {product.description && (
          <p className="line-clamp-3 text-sm leading-6 text-muted">
            {product.description}
          </p>
        )}

        <div className="mt-auto space-y-3 pt-1">
          {product.sellerName && (
            <p
              className="flex items-center gap-1.5 text-xs text-muted"
              title={product.sellerName}
            >
              <Store className="h-3.5 w-3.5 shrink-0" aria-hidden="true" />
              <span className="truncate">{product.sellerName}</span>
            </p>
          )}

          <div className="space-y-2 border-t border-line pt-3">
            {hasValidLink ? (
              <a
                href={product.productUrl}
                target="_blank"
                rel="noopener noreferrer"
                className="flex w-full items-center justify-center gap-1.5 rounded-xl border border-line px-3 py-2.5 text-sm font-semibold text-ink transition-colors duration-200 hover:border-brand hover:text-brand-strong focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-brand focus-visible:ring-offset-2"
              >
                مشاهده در باسلام
                <ExternalLink className="h-4 w-4" aria-hidden="true" />
                <span className="sr-only"> (در پنجره جدید باز می‌شود)</span>
              </a>
            ) : (
              <span className="flex w-full items-center justify-center rounded-xl border border-line px-3 py-2.5 text-sm text-muted">
                لینک محصول در دسترس نیست
              </span>
            )}

            <button
              type="button"
              onClick={() => onPurchase(product)}
              data-product-id={product.id}
              aria-describedby={purchaseMessage ? purchaseStatusId : undefined}
              className="flex w-full items-center justify-center gap-1.5 rounded-xl bg-brand px-3 py-2.5 text-sm font-bold text-white shadow-[0_4px_12px_rgba(255,92,53,0.22)] transition-all duration-200 hover:bg-brand-strong active:scale-[0.98] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-brand focus-visible:ring-offset-2"
            >
              <ShoppingBag className="h-4 w-4" aria-hidden="true" />
              خرید این محصول
            </button>
          </div>

          {purchaseMessage && (
            <p
              id={purchaseStatusId}
              role="status"
              aria-live="polite"
              data-product-id={product.id}
              className="flex items-start gap-2 rounded-xl border border-line bg-[#fafafa] px-3 py-2 text-xs leading-5 text-muted"
            >
              <Info
                className="mt-0.5 h-3.5 w-3.5 shrink-0 text-brand"
                aria-hidden="true"
              />
              <span>{purchaseMessage}</span>
            </p>
          )}
        </div>
      </div>
    </article>
  );
}
