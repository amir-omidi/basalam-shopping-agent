import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import App from './App';
import {
  FINAL_MESSAGE,
  FINAL_TITLE,
  WALLET_SOURCE_SENTENCE,
  makeProduct,
  makeSession,
} from './test/checkoutFixtures';
import type { CheckoutWorkflowProduct } from './services/internalCheckoutApi';

function jsonResponse(body: unknown, status = 200): Response {
  return {
    ok: status >= 200 && status < 300,
    status,
    json: async () => body,
  } as Response;
}

const recommendations = [
  {
    id: 101,
    title: 'هدفون بلوتوثی',
    summary: 'هدفون بی‌سیم برای تست',
    priceDisplay: '۲۵۰٬۰۰۰ تومان',
    productUrl: 'https://basalam.com/product/101/headphone',
    imageUrl: 'https://basalam.com/img/101.jpg',
    vendor: 'فروشگاه اول',
  },
  {
    id: 202,
    title: 'ساعت هوشمند',
    summary: 'ساعت ورزشی برای تست',
    priceDisplay: '۳۲۰٬۰۰۰ تومان',
    productUrl: 'https://basalam.com/product/202/watch',
    imageUrl: 'https://basalam.com/img/202.jpg',
    vendor: 'فروشگاه دوم',
  },
];

function productFromRequest(raw: Record<string, unknown>): CheckoutWorkflowProduct {
  const rawId = String(raw.id ?? '');
  const match = rawId.match(/(\d+)$/) ?? String(raw.productUrl ?? '').match(/\/product\/(\d+)/);
  const productId = Number(match?.[1] ?? 500);
  const price = typeof raw.price === 'number' ? raw.price : productId === 202 ? 320000 : 250000;
  return makeProduct({
    id: String(productId),
    productId,
    sourceId: rawId,
    name: String(raw.name ?? ''),
    price,
    priceLabel: typeof raw.priceLabel === 'string' ? raw.priceLabel : null,
    effectivePrice: price,
    priceSource: typeof raw.price === 'number' ? 'product.price' : 'priceLabel',
    sellerName: typeof raw.sellerName === 'string' ? raw.sellerName : null,
    description: typeof raw.description === 'string' ? raw.description : null,
    productUrl: typeof raw.productUrl === 'string' ? raw.productUrl : null,
    imageUrl: typeof raw.imageUrl === 'string' ? raw.imageUrl : null,
    analysisNotes: [],
  });
}

type WorkflowCall = {
  method: string;
  path: string;
  body: Record<string, unknown> | null;
};

function installFetch(options: { deferSecondStart?: boolean } = {}) {
  const calls: WorkflowCall[] = [];
  const allUrls: string[] = [];
  const sessions = new Map<
    string,
    { completed: number; product: CheckoutWorkflowProduct; id: string }
  >();
  let workflowCounter = 0;
  let pendingSecondStart:
    | { resolve: (response: Response) => void; body: Record<string, unknown> }
    | null = null;

  const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = String(input);
    const method = init?.method ?? 'GET';
    allUrls.push(`${method} ${url}`);
    const body =
      typeof init?.body === 'string'
        ? (JSON.parse(init.body) as Record<string, unknown>)
        : null;

    if (url.endsWith('/api/request') && method === 'POST') {
      return jsonResponse({ sessionId: 'shopping-session-1', state: 'UNDERSTAND' });
    }
    if (url.includes('/api/state?')) {
      return jsonResponse({
        state: 'PRESENT',
        busy: false,
        awaitingUser: false,
        assistantMessage: null,
        error: null,
        progress: ['پیشنهادها آماده شدند.'],
        recommendations,
      });
    }
    if (url.endsWith('/api/internal-checkout/workflow/start') && method === 'POST') {
      calls.push({ method, path: '/api/internal-checkout/workflow/start', body });
      const product = productFromRequest(
        (body?.product ?? {}) as Record<string, unknown>,
      );
      if (options.deferSecondStart && product.productId === 202) {
        return new Promise<Response>((resolve) => {
          pendingSecondStart = { resolve, body: body ?? {} };
        });
      }
      const id = `wf_${++workflowCounter}`;
      const session = { completed: 1, product, id };
      sessions.set(id, session);
      return jsonResponse(makeSession({ sessionId: id, completedStages: 1, product }));
    }
    if (
      url.includes('/api/internal-checkout/workflow/') &&
      url.endsWith('/advance') &&
      method === 'POST'
    ) {
      const id = url.split('/workflow/')[1].split('/advance')[0];
      calls.push({ method, path: `/api/internal-checkout/workflow/${id}/advance`, body });
      const session = sessions.get(id);
      if (!session) return jsonResponse({ error: 'not found' }, 404);
      session.completed = Math.min(7, session.completed + 1);
      return jsonResponse(
        makeSession({
          sessionId: id,
          completedStages: session.completed,
          product: session.product,
        }),
      );
    }
    return jsonResponse({ error: 'not found' }, 404);
  });

  vi.stubGlobal('fetch', fetchMock);
  return {
    fetchMock,
    calls,
    allUrls,
    sessions,
    getPendingSecondStart: () => pendingSecondStart,
    completeSecondStart: () => {
      if (!pendingSecondStart) throw new Error('second start was not called');
      const { resolve, body } = pendingSecondStart;
      pendingSecondStart = null;
      const product = productFromRequest(
        (body.product ?? {}) as Record<string, unknown>,
      );
      const id = `wf_${++workflowCounter}`;
      sessions.set(id, { completed: 1, product, id });
      resolve(jsonResponse(makeSession({ sessionId: id, completedStages: 1, product })));
    },
  };
}

async function runSearch(user: ReturnType<typeof userEvent.setup>) {
  const input = screen.getByLabelText('درخواست خرید خود را بنویسید');
  await user.type(input, 'هدفون');
  await user.click(screen.getByRole('button', { name: 'ارسال درخواست' }));
  await screen.findByText('پیشنهادهای ایجنت برای تو');
  await screen.findAllByRole('button', { name: 'خرید این محصول' });
}

afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

describe('App purchase investigation wiring', () => {
  it('performs zero checkout activity when the site is opened', () => {
    const fetchMock = vi.fn();
    vi.stubGlobal('fetch', fetchMock);

    render(<App />);

    expect(fetchMock).not.toHaveBeenCalled();
    expect(screen.queryByText('روند بررسی خرید')).not.toBeInTheDocument();
    expect(screen.queryByText(/امکان خرید این محصول/)).not.toBeInTheDocument();
    expect(screen.queryByText(/بک‌اند/)).not.toBeInTheDocument();
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  it('starts the backend workflow only after purchase and renders progressive backend results', async () => {
    const harness = installFetch();
    const user = userEvent.setup();
    render(<App />);

    expect(harness.fetchMock).not.toHaveBeenCalled();
    await runSearch(user);

    expect(
      harness.allUrls.some((entry) => entry.includes('/internal-checkout')),
    ).toBe(false);
    expect(
      screen.queryByText(
        'امکان خرید این محصول به‌زودی فعال می‌شود؛ این قابلیت پس از اتصال به سرویس خرید باسلام در دسترس قرار می‌گیرد.',
      ),
    ).not.toBeInTheDocument();

    await user.click(screen.getAllByRole('button', { name: 'خرید این محصول' })[0]);

    const region = await screen.findByRole('region', { name: 'روند بررسی خرید' });
    await waitFor(() => {
      expect(screen.getByTestId('workflow-final-summary')).toBeInTheDocument();
    });

    const startCall = harness.calls.find(
      (call) => call.path === '/api/internal-checkout/workflow/start',
    );
    expect(startCall).toBeDefined();
    expect(startCall?.body).toEqual({
      product: expect.objectContaining({
        id: '101',
        name: 'هدفون بلوتوثی',
        productUrl: 'https://basalam.com/product/101/headphone',
        imageUrl: 'https://basalam.com/img/101.jpg',
        sellerName: 'فروشگاه اول',
        description: 'هدفون بی‌سیم برای تست',
        priceLabel: '۲۵۰٬۰۰۰ تومان',
      }),
    });
    expect(harness.calls.filter((call) => call.path.endsWith('/advance'))).toHaveLength(6);

    // No legacy dashboard, preview, live execution, or startup route was touched.
    expect(
      harness.allUrls.some(
        (entry) =>
          entry.includes('/overview') ||
          entry.includes('/mock-execute') ||
          entry.includes('/live-read-only-execute') ||
          entry.includes('/preview'),
      ),
    ).toBe(false);

    // Backend JSON and honest labels appear in the section.
    expect(within(region).getByText('/web/v1/order/basket/item')).toBeInTheDocument();
    expect(
      within(region).getAllByText('/web/v1/order/invoice/7002/payment').length,
    ).toBeGreaterThanOrEqual(2);
    const basketPayload = within(region).getByTestId(
      'operation-payload-basket_add_item',
    ).textContent;
    expect(basketPayload).toContain('"productId": 101');
    expect(
      within(region).getAllByText('حالت Mock (شبیه‌سازی محلی)').length,
    ).toBeGreaterThan(0);
    expect(
      within(region).getAllByText('اجرای واقعی در باسلام: انجام نشد').length,
    ).toBeGreaterThan(0);
    expect(
      within(region).getAllByText(WALLET_SOURCE_SENTENCE, { exact: false }).length,
    ).toBeGreaterThan(0);
    expect(within(region).getByText(FINAL_TITLE)).toBeInTheDocument();
    expect(within(region).getByText(FINAL_MESSAGE)).toBeInTheDocument();
    expect(within(region).queryByText(/خرید با موفقیت|پرداخت با موفقیت انجام شد/)).not.toBeInTheDocument();
  });

  it('starts a fresh workflow for another product with no stale product data or results', async () => {
    const harness = installFetch({ deferSecondStart: true });
    const user = userEvent.setup();
    render(<App />);
    await runSearch(user);

    // Complete the first product workflow.
    await user.click(screen.getAllByRole('button', { name: 'خرید این محصول' })[0]);
    await screen.findByTestId('workflow-final-summary');
    let region = screen.getByRole('region', { name: 'روند بررسی خرید' });
    expect(within(region).getByText('هدفون بلوتوثی')).toBeInTheDocument();

    // Click the second product; its start request is held pending to verify reset.
    await user.click(screen.getAllByRole('button', { name: 'خرید این محصول' })[1]);
    await waitFor(() => {
      expect(harness.getPendingSecondStart()).not.toBeNull();
    });

    region = screen.getByRole('region', { name: 'روند بررسی خرید' });
    expect(within(region).getByText('ساعت هوشمند')).toBeInTheDocument();
    expect(within(region).queryByText('هدفون بلوتوثی')).not.toBeInTheDocument();
    expect(within(region).queryByTestId('workflow-final-summary')).not.toBeInTheDocument();
    expect(
      within(region).getByText('در حال شروع جلسهٔ بررسی خرید و ساخت درخواست‌های بک‌اند...'),
    ).toBeInTheDocument();

    harness.completeSecondStart();
    await waitFor(() => {
      expect(screen.getByTestId('workflow-final-summary')).toBeInTheDocument();
    });

    const startCalls = harness.calls.filter(
      (call) => call.path === '/api/internal-checkout/workflow/start',
    );
    expect(startCalls).toHaveLength(2);
    expect(startCalls[1].body).toEqual({
      product: expect.objectContaining({
        id: '202',
        name: 'ساعت هوشمند',
        productUrl: 'https://basalam.com/product/202/watch',
      }),
    });
    expect(harness.calls.filter((call) => call.path === '/api/internal-checkout/workflow/wf_1/advance')).toHaveLength(6);
    expect(harness.calls.filter((call) => call.path === '/api/internal-checkout/workflow/wf_2/advance')).toHaveLength(6);

    region = screen.getByRole('region', { name: 'روند بررسی خرید' });
    expect(within(region).getByText('ساعت هوشمند')).toBeInTheDocument();
    expect(within(region).queryByText('هدفون بلوتوثی')).not.toBeInTheDocument();
    const basketPayload = within(region).getByTestId(
      'operation-payload-basket_add_item',
    ).textContent;
    expect(basketPayload).toContain('"productId": 202');
    expect(basketPayload).not.toContain('"productId": 101');
  });
});
