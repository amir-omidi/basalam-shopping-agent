import type { RecommendedProduct } from '../types/agent';

const persianNumberFormatter = new Intl.NumberFormat('fa-IR');

export function formatPrice(product: RecommendedProduct): string | null {
  if (product.priceLabel && product.priceLabel.trim().length > 0) {
    return product.priceLabel;
  }
  if (typeof product.price === 'number' && Number.isFinite(product.price)) {
    return `${persianNumberFormatter.format(product.price)} تومان`;
  }
  return null;
}

export function formatEventTime(timestamp: string): string {
  const date = new Date(timestamp);
  if (Number.isNaN(date.getTime())) {
    return '';
  }
  return date.toLocaleTimeString('fa-IR', {
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
  });
}

export function formatEventDateTime(timestamp: string): string {
  const date = new Date(timestamp);
  if (Number.isNaN(date.getTime())) {
    return timestamp;
  }
  return date.toLocaleString('fa-IR', {
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
  });
}

/**
 * Only direct HTTP(S) Basalam links are allowed for product cards.
 * The frontend never builds, repairs, or guesses a product URL.
 */
export function isBasalamProductUrl(value: string | undefined | null): value is string {
  if (!value) {
    return false;
  }
  try {
    const url = new URL(value);
    const host = url.hostname.toLowerCase();
    const isBasalamHost = host === 'basalam.com' || host === 'www.basalam.com';
    return (
      (url.protocol === 'http:' || url.protocol === 'https:') &&
      isBasalamHost &&
      url.pathname.length > 1
    );
  } catch {
    return false;
  }
}
