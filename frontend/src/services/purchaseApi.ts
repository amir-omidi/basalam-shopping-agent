import type { RecommendedProduct } from '../types/agent';

/** Purchase is not implemented in the Java backend yet. */
export const PURCHASE_AVAILABLE = false;

export type PurchaseResult = {
  status: 'unavailable';
  productId: string;
  message: string;
};

/**
 * Isolated placeholder purchase handler for a single selected product.
 * When the Java purchase endpoint is ready, replace this body with a call
 * to that endpoint. Until then it never simulates or claims a purchase.
 */
export async function purchaseProduct(
  product: RecommendedProduct,
): Promise<PurchaseResult> {
  return {
    status: 'unavailable',
    productId: product.id,
    message:
      'امکان خرید این محصول به‌زودی فعال می‌شود؛ این قابلیت پس از اتصال به سرویس خرید باسلام در دسترس قرار می‌گیرد.',
  };
}
