import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import InternalCheckoutSection, {
  INTERNAL_CHECKOUT_SUBTITLE,
  INTERNAL_CHECKOUT_TITLE,
} from './InternalCheckoutSection';
import type { RecommendedProduct } from '../types/agent';
import {
  FACTOR_INVOICE_NOTICE,
  FINAL_MESSAGE,
  FINAL_TITLE,
  WALLET_SOURCE_SENTENCE,
  makeSession,
} from '../test/checkoutFixtures';

const frontendProduct: RecommendedProduct = {
  id: '101',
  name: 'محصول آزمایشی',
  price: 250000,
  priceLabel: '۲۵۰٬۰۰۰ تومان',
  description: 'توضیح کوتاه محصول',
  productUrl: 'https://basalam.com/product/101/test',
  sellerName: 'فروشنده آزمایشی',
};

afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

describe('InternalCheckoutSection', () => {
  it('uses the required section name and shows the starting state without any network call', () => {
    const fetchMock = vi.fn();
    vi.stubGlobal('fetch', fetchMock);

    render(
      <InternalCheckoutSection
        product={frontendProduct}
        session={null}
        phase="starting"
        error={null}
      />,
    );

    expect(screen.getByText(INTERNAL_CHECKOUT_TITLE)).toBeInTheDocument();
    expect(screen.getByText(INTERNAL_CHECKOUT_SUBTITLE)).toBeInTheDocument();
    expect(screen.getByText('محصول آزمایشی')).toBeInTheDocument();
    expect(
      screen.getByText('در حال شروع جلسهٔ بررسی خرید و ساخت درخواست‌های بک‌اند...'),
    ).toBeInTheDocument();
    expect(fetchMock).not.toHaveBeenCalled();

    expect(
      screen.queryByText('مهندسی معکوس و زیرساخت خرید باسلام'),
    ).not.toBeInTheDocument();
    expect(
      screen.queryByText(
        'امکان خرید این محصول به‌زودی فعال می‌شود؛ این قابلیت پس از اتصال به سرویس خرید باسلام در دسترس قرار می‌گیرد.',
      ),
    ).not.toBeInTheDocument();
  });

  it('renders stages progressively based on backend completion and shows the running stage', () => {
    const session = makeSession({ completedStages: 2 });
    render(
      <InternalCheckoutSection
        product={frontendProduct}
        session={session}
        phase="running"
        error={null}
      />,
    );

    expect(screen.getByTestId('workflow-stage-product_analysis')).toBeInTheDocument();
    expect(screen.getByTestId('workflow-stage-basket_request')).toBeInTheDocument();
    expect(screen.getByTestId('workflow-stage-shipping_address')).toBeInTheDocument();
    expect(
      within(screen.getByTestId('workflow-stage-shipping_address')).getByText(
        'در حال بررسی...',
      ),
    ).toBeInTheDocument();
    expect(screen.queryByTestId('workflow-stage-factor_request')).not.toBeInTheDocument();
    expect(screen.queryByTestId('workflow-stage-wallet_payment')).not.toBeInTheDocument();
    expect(screen.queryByTestId('workflow-final-summary')).not.toBeInTheDocument();

    // Backend product technical values are visible in the product analysis card.
    expect(screen.getByText('شناسه محصول')).toBeInTheDocument();
    expect(screen.getAllByText('101').length).toBeGreaterThan(0);
    expect(screen.getByText('تعداد')).toBeInTheDocument();
    expect(screen.getByText('تنوع (variationId)')).toBeInTheDocument();
    expect(screen.getByText('ندارد / تعیین‌نشده')).toBeInTheDocument();
    expect(screen.getByText('قیمت مورد استفاده')).toBeInTheDocument();

    // The completed basket stage shows its endpoint and generated JSON immediately.
    const basketCard = screen.getByTestId('operation-card-basket_add_item');
    expect(within(basketCard).getByText('POST')).toBeInTheDocument();
    expect(within(basketCard).getByText('/web/v1/order/basket/item')).toBeInTheDocument();
    expect(within(basketCard).getByText('حالت Mock (شبیه‌سازی محلی)')).toBeInTheDocument();
    expect(
      within(basketCard).getByText('اجرای واقعی در باسلام: انجام نشد'),
    ).toBeInTheDocument();
    expect(within(basketCard).getByText('سبد واقعی باسلام تغییر نکرد.', { exact: false })).toBeInTheDocument();
    const payloadText = within(basketCard).getByTestId(
      'operation-payload-basket_add_item',
    ).textContent;
    expect(payloadText).toContain('"productId": 101');
    expect(payloadText).toContain('"quantity": 1');
    expect(payloadText).toContain('"variationId": null');
  });

  it('shows all investigation stages, honest mock/preview labels, wallet payloads and final summary', async () => {
    const user = userEvent.setup();
    const session = makeSession({ completedStages: 7 });
    render(
      <InternalCheckoutSection
        product={frontendProduct}
        session={session}
        phase="completed"
        error={null}
      />,
    );

    for (const id of [
      'product_analysis',
      'basket_request',
      'shipping_address',
      'factor_request',
      'payable_invoice',
      'wallet_payment',
      'order_verification',
    ]) {
      expect(screen.getByTestId(`workflow-stage-${id}`)).toBeInTheDocument();
    }

    // Factor and Invoice unresolved transition notice is prominent.
    const invoiceStage = screen.getByTestId('workflow-stage-payable_invoice');
    expect(within(invoiceStage).getByText(FACTOR_INVOICE_NOTICE)).toBeInTheDocument();
    expect(within(invoiceStage).getByText('/web/v1/order/invoice/payable')).toBeInTheDocument();
    expect(within(invoiceStage).getByText('/web/v1/order/invoice/7002')).toBeInTheDocument();
    expect(within(invoiceStage).getByText('template: /web/v1/order/invoice/{id}')).toBeInTheDocument();

    // Wallet payment stage: endpoint, source sentence, mock vs preview-only, and no real payment claim.
    const walletStage = screen.getByTestId('workflow-stage-wallet_payment');
    expect(
      within(walletStage).getAllByText(WALLET_SOURCE_SENTENCE, { exact: false }).length,
    ).toBeGreaterThan(0);
    expect(
      within(walletStage).getAllByText('/web/v1/order/invoice/7002/payment').length,
    ).toBeGreaterThanOrEqual(2);
    const walletCard = screen.getByTestId('operation-card-invoice_payment_wallet');
    expect(within(walletCard).getByText('POST')).toBeInTheDocument();
    expect(within(walletCard).getByText('حالت Mock (شبیه‌سازی محلی)')).toBeInTheDocument();
    expect(within(walletCard).getByText('پرداخت واقعی: تأیید نشده')).toBeInTheDocument();
    expect(within(walletCard).getByText('اجرای واقعی در باسلام: انجام نشد')).toBeInTheDocument();
    const walletPayload = within(walletCard).getByTestId(
      'operation-payload-invoice_payment_wallet',
    ).textContent;
    expect(walletPayload).toContain('"payDrivers"');
    expect(walletPayload).toContain('"wallet"');
    expect(walletPayload).not.toContain('"invoiceId"');

    const mixedCard = screen.getByTestId('operation-card-invoice_payment_mixed');
    expect(
      within(mixedCard).getByText('فقط ساخت درخواست — اجرا نشد'),
    ).toBeInTheDocument();
    const mixedPayload = within(mixedCard).getByTestId(
      'operation-payload-invoice_payment_mixed',
    ).textContent;
    expect(mixedPayload).toContain('"onlinePayment"');
    expect(mixedPayload).toContain('"wallet"');
    expect(within(mixedCard).getByText('پرداخت واقعی: تأیید نشده')).toBeInTheDocument();

    // Order verification is explicitly unverified because no real order exists.
    const verification = screen.getByTestId('workflow-stage-order_verification');
    expect(within(verification).getByText('نیازمند تأیید')).toBeInTheDocument();
    expect(within(verification).getByText('/v1/customer-orders')).toBeInTheDocument();
    expect(within(verification).getByText('/v1/customer-orders/8001')).toBeInTheDocument();
    expect(within(verification).getByText('template: /v1/customer-orders/{id}')).toBeInTheDocument();
    expect(
      within(verification).getByText('سفارش واقعی ایجاد یا تأیید نشد.', { exact: false }),
    ).toBeInTheDocument();

    // Expandable JSON details for a completed operation.
    const basketCard = screen.getByTestId('operation-card-basket_add_item');
    const details = basketCard.querySelector('details');
    expect(details).not.toBeNull();
    expect(details).not.toHaveAttribute('open');
    await user.click(within(basketCard).getByText('جزئیات کامل JSON و نتیجهٔ اجرا'));
    expect(details).toHaveAttribute('open');
    expect(within(basketCard).getByText('Preview کامل بک‌اند')).toBeInTheDocument();
    expect(within(basketCard).getByText('پاسخ خام شبیه‌سازی/اجرا (پاک‌سازی‌شده)')).toBeInTheDocument();

    // Backend-driven final conclusion.
    const summary = screen.getByTestId('workflow-final-summary');
    expect(within(summary).getByText(FINAL_TITLE)).toBeInTheDocument();
    expect(within(summary).getByText(FINAL_MESSAGE)).toBeInTheDocument();
    expect(within(summary).getByText('مسیر API داخلی سبد خرید شناسایی شد.')).toBeInTheDocument();
    expect(
      within(summary).getByText('تبدیل Factor به Invoice قابل پرداخت هنوز تأیید نشده است.'),
    ).toBeInTheDocument();
    expect(
      within(summary).getByText('درخواست واقعی به باسلام: ۰'),
    ).toBeInTheDocument();

    expect(screen.queryByText(/بک‌اند داخلی خرید در دسترس نیست/)).not.toBeInTheDocument();
    expect(screen.queryByText(/پرداخت با موفقیت انجام شد/)).not.toBeInTheDocument();
    expect(screen.queryByText(/خرید با موفقیت/)).not.toBeInTheDocument();
    expect(
      screen.queryByText('مهندسی معکوس و زیرساخت خرید باسلام'),
    ).not.toBeInTheDocument();
  });

  it('shows a compact error state after a purchase-triggered failure without dashboard controls', () => {
    render(
      <InternalCheckoutSection
        product={frontendProduct}
        session={null}
        phase="error"
        error="ارتباط با بک‌اند برقرار نشد؛ بررسی خرید متوقف شد."
      />,
    );
    expect(screen.getByRole('alert')).toHaveTextContent(
      'ارتباط با بک‌اند برقرار نشد؛ بررسی خرید متوقف شد.',
    );
    expect(screen.queryByRole('button')).not.toBeInTheDocument();
    expect(screen.queryByText('مشاهدهٔ بخش')).not.toBeInTheDocument();
  });
});
