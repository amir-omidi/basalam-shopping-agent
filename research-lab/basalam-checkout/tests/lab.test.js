import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';

import {
  createHttpClient,
  resolveResearchMode,
  SafetyError,
  HttpError,
} from '../src/common/http-client.js';
import {
  redactHeaders,
  redactObject,
  redactString,
  redactUrl,
  writeResults,
} from '../src/common/logger.js';
import { describeAuth, getAuthHeaders } from '../src/common/auth.js';
import { startMockServer, MOCK_FIXTURES } from '../src/mock/mock-server.js';
import {
  readBasket,
  readBasketSummary,
  summarizeBasket,
  buildAddBasketItemRequest,
  buildBatchAddBasketItemsRequest,
  addBasketItem,
  addBasketItemsBatch,
  deleteBasketItem,
  readShippingRates,
  selectShippingRates,
  readAddresses,
  selectBasketAddress,
  selectDeliveryMethod,
  compareInternalAndOfficialBasket,
} from '../src/basket/basket-research.js';
import {
  createFactor,
  addFactorItems,
  getFactor,
  createFactorAndAddItems,
  getPayableInvoices,
  getUnpaidInvoices,
  getInvoice,
  extractCheckoutCosts,
  summarizeFactor,
  summarizeInvoice,
  FACTOR_STATUS,
  FACTOR_PAYMENT_METHOD,
} from '../src/invoice/invoice-research.js';
import {
  PAYMENT_TYPES,
  DRIVER_IDS,
  normalizeDriver,
  normalizePaymentDrivers,
  flattenPaymentDrivers,
  findDriverById,
  applyPaymentDriverFallback,
  selectPaymentAmount,
  buildInternalPaymentBody,
  buildPaymentResultCallback,
  discoverPaymentDrivers,
  payInternalInvoice,
  payInternalFactor,
  buildOfficialPaymentRequest,
  payOfficialInvoice,
  buildOfficialBalanceRequest,
  readOfficialWalletBalance,
  buildOfficialSpendCreditRequest,
  spendCreditMockOnly,
  SPEND_CREDIT_MOCK_EXAMPLE,
  SPEND_CREDIT_DOCUMENTED_FACTS,
} from '../src/payment/payment-research.js';
import {
  readOfficialBasket,
  readOfficialPayableInvoices,
  readOfficialUnpaidInvoices,
  readOfficialCustomerOrders,
  readOfficialCustomerOrder,
  readOfficialPayMethods,
  inspectOrderVerificationFields,
} from '../src/common/official-api.js';

const FAKE_TOKEN = 'fake-mock-token-for-tests-only-123';
const FAKE_COOKIE = 'fake_session=fake-cookie-for-tests-only';
const FAKE_CSRF = 'fake-csrf-for-tests-only';

function fakeEnv(overrides = {}) {
  return {
    RESEARCH_MODE: 'mock',
    BASALAM_BEARER_TOKEN: FAKE_TOKEN,
    BASALAM_COOKIE: FAKE_COOKIE,
    BASALAM_CSRF_TOKEN: FAKE_CSRF,
    ...overrides,
  };
}

function makeMockClient(server, options = {}) {
  return createHttpClient({
    mode: 'mock',
    mockBaseUrl: server.baseUrl,
    env: options.env || fakeEnv(),
    timeoutMs: options.timeoutMs,
  });
}

async function withServer(fn) {
  const server = await startMockServer();
  try {
    return await fn(server);
  } finally {
    await server.close();
  }
}

async function rejectsCode(promise, code) {
  await assert.rejects(promise, (error) => {
    assert.equal(error.code, code);
    return true;
  });
}

test('mode resolution defaults to mock and rejects unknown modes', () => {
  assert.equal(resolveResearchMode({}), 'mock');
  assert.equal(resolveResearchMode({ RESEARCH_MODE: '' }), 'mock');
  assert.equal(resolveResearchMode({ RESEARCH_MODE: 'mock' }), 'mock');
  assert.equal(resolveResearchMode({ RESEARCH_MODE: 'live-read-only' }), 'live-read-only');
  assert.throws(
    () => resolveResearchMode({ RESEARCH_MODE: 'live-write' }),
    (error) => error instanceof SafetyError && error.code === 'INVALID_RESEARCH_MODE',
  );
});

test('mock mode requires a local loopback mock base and cannot target live hosts', () => {
  assert.throws(
    () => createHttpClient({ mode: 'mock', env: fakeEnv() }),
    (error) => error.code === 'MOCK_BASE_REQUIRED',
  );
  assert.throws(
    () => createHttpClient({ mode: 'mock', mockBaseUrl: 'https://services.basalam.com', env: fakeEnv() }),
    (error) => error.code === 'MOCK_HOST_FORBIDDEN',
  );
  assert.throws(
    () => createHttpClient({ mode: 'mock', mockBaseUrl: 'http://example.com', env: fakeEnv() }),
    (error) => error.code === 'MOCK_HOST_FORBIDDEN',
  );
  const local = createHttpClient({
    mode: 'mock',
    mockBaseUrl: 'http://127.0.0.1:45678',
    env: fakeEnv(),
  });
  assert.equal(local.mode, 'mock');
});

test('live-read-only hard-blocks ALL live state-changing methods with no override', async () => {
  const client = createHttpClient({ mode: 'live-read-only', env: fakeEnv() });
  const originalFetch = globalThis.fetch;
  let fetchCalls = 0;
  globalThis.fetch = async () => {
    fetchCalls += 1;
    throw new Error('network must not be reached for blocked live writes');
  };
  try {
    const blockedCalls = [
      () => client.requestOperation('basket.add', { body: { productId: 1 } }),
      () => client.requestOperation('basket.addBatch', { body: { items: [] } }),
      () => client.requestOperation('basket.itemDelete', { pathParams: { id: 501 } }),
      () => client.requestOperation('basket.shippingRatesSelect', { body: { rateId: 1 } }),
      () => client.requestOperation('basket.addressSelect', { body: { addressId: 1 } }),
      () => client.requestOperation('basket.deliveryMethodSelect', { body: { deliveryMethod: 'post' } }),
      () => client.requestOperation('factor.create', { body: { userId: 1, vendorId: 1 } }),
      () => client.requestOperation('factor.addItems', { body: {} }),
      () => client.requestOperation('invoice.payment', { pathParams: { id: 7002 }, body: {} }),
      () => client.requestOperation('factor.pay', { pathParams: { factorId: 9001 }, body: {} }),
      () => client.requestOperation('official.invoicePayment', { pathParams: { invoice_id: 7002 }, body: {} }),
      () => client.requestOperation('official.walletBalance', { pathParams: { user_id: 123 }, body: { filters: [] } }),
      () => client.requestOperation('official.spendCredit', { pathParams: { user_id: 123 }, body: {} }),
      () => client.requestOperation('official.paymentCallback', { pathParams: { payment_id: 1 }, query: { callback: 'x' } }),
      // The client deliberately has no ALLOW_LIVE_WRITES-style switch. An
      // accidental option is ignored, and the hard guard still rejects.
      () =>
        client.request({
          method: 'POST',
          base: 'officialGateway',
          path: '/v1/invoices/7002/payments',
          body: {},
          allowLiveWrites: true,
        }),
    ];
    for (const call of blockedCalls) {
      await rejectsCode(call(), 'LIVE_STATE_CHANGING_BLOCKED');
    }
    await rejectsCode(
      client.request({ method: 'PUT', base: 'internal', path: '/web/v1/order/basket/address', body: {} }),
      'LIVE_STATE_CHANGING_BLOCKED',
    );
    await rejectsCode(
      client.request({ method: 'PATCH', base: 'internal', path: '/web/v1/order/basket/items/echo', body: {} }),
      'LIVE_STATE_CHANGING_BLOCKED',
    );
    await rejectsCode(
      client.request({ method: 'DELETE', base: 'internal', path: '/web/v1/order/factors/9001' }),
      'LIVE_STATE_CHANGING_BLOCKED',
    );
    assert.equal(fetchCalls, 0);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test('live-read-only rejects non-allowlisted host/origin tricks and GET bodies', async () => {
  const client = createHttpClient({ mode: 'live-read-only', env: fakeEnv() });
  const originalFetch = globalThis.fetch;
  let fetchCalls = 0;
  globalThis.fetch = async () => {
    fetchCalls += 1;
    throw new Error('network must not be reached');
  };
  try {
    await rejectsCode(
      client.request({ method: 'GET', base: 'internal', path: '//evil.example/x' }),
      'INVALID_PATH',
    );
    await rejectsCode(
      client.request({ method: 'GET', base: 'internal', path: '/web/v1/order/basket', body: { x: 1 } }),
      'GET_BODY_FORBIDDEN',
    );
    await rejectsCode(
      client.request({ method: 'GET', base: 'internal', path: 'web/v1/order/basket' }),
      'INVALID_PATH',
    );
    assert.equal(fetchCalls, 0);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test('mock mode rejects redirects and does not retry HTTP failures', async () => {
  await withServer(async (server) => {
    const client = makeMockClient(server);
    await rejectsCode(
      client.request({ method: 'GET', base: 'internal', path: '/redirect' }),
      'REDIRECT_BLOCKED',
    );
    assert.equal(server.state.requests.length, 1);
    assert.equal(server.state.requests[0].pathname, '/redirect');

    await assert.rejects(
      client.request({ method: 'GET', base: 'internal', path: '/flaky' }),
      (error) => error instanceof HttpError && error.status === 500,
    );
    assert.equal(server.state.flakyHits, 1, 'client must not automatically retry');
  });
});

test('mock basket read sends observed internal path/query/headers and redacts secrets', async () => {
  await withServer(async (server) => {
    const client = makeMockClient(server);
    const { response, basket, summary } = await readBasket(client, {
      refresh: true,
      source_page: 'basket',
    });
    assert.equal(response.status, 200);
    assert.equal(basket.id, 7001);
    assert.equal(summary.itemCount, 1);
    assert.deepEqual(summary.itemIds, [501]);

    const captured = server.state.requests[0];
    assert.equal(captured.method, 'GET');
    assert.equal(captured.pathname, '/web/v1/order/basket');
    assert.deepEqual(captured.query, { refresh: 'true', source_page: 'basket' });
    assert.equal(captured.headers.authorization, `Bearer ${FAKE_TOKEN}`);
    assert.equal(captured.headers.cookie, FAKE_COOKIE);
    assert.equal(captured.headers['x-csrf-token'], FAKE_CSRF);
    const clientInfo = JSON.parse(captured.headers['x-client-info']);
    assert.equal(clientInfo.project, 'dalan');
    assert.equal(clientInfo.name, 'web.public');
    assert.equal(clientInfo.version, '4.0.39');
    assert.equal(clientInfo.deviceId, 'research-lab-mock');

    const record = response.record;
    assert.equal(record.requestHeaders.Authorization, '[REDACTED]');
    assert.equal(record.requestHeaders.Cookie, '[REDACTED]');
    assert.equal(record.requestHeaders['X-CSRF-Token'], '[REDACTED]');
    assert.equal(record.method, 'GET');
    assert.equal(record.status, 200);
    assert.equal(record.contentType.includes('application/json'), true);
    assert.equal(record.requestBody, undefined);
    const serialized = JSON.stringify(client.records);
    for (const secret of [FAKE_TOKEN, FAKE_COOKIE, FAKE_CSRF]) {
      assert.equal(serialized.includes(secret), false);
    }
  });
});

test('basket add defaults, variation/quantity fields, batch body, and item deletion', async () => {
  await withServer(async (server) => {
    const client = makeMockClient(server);

    assert.deepEqual(buildAddBasketItemRequest({ productId: 10001 }), {
      query: { light: 'false' },
      body: { productId: 10001, quantity: 1, variationId: null },
    });
    assert.deepEqual(
      buildAddBasketItemRequest({ productId: 10001, quantity: 2, variationId: 20001, isLight: true }),
      {
        query: { light: 'true' },
        body: { productId: 10001, quantity: 2, variationId: 20001 },
      },
    );
    assert.deepEqual(buildBatchAddBasketItemsRequest({ items: [{ product_id: 1 }] }), {
      query: { light: 'true' },
      body: { items: [{ product_id: 1 }], type: 'default' },
    });
    assert.throws(() => buildAddBasketItemRequest({ productId: 0 }), TypeError);
    assert.throws(() => buildAddBasketItemRequest({ productId: 1, quantity: 0 }), TypeError);

    const first = await addBasketItem(client, { productId: 10001 });
    assert.equal(first.result.id, 502);
    assert.deepEqual(server.state.requests.at(-1).query, { light: 'false' });
    assert.deepEqual(server.state.requests.at(-1).body, {
      productId: 10001,
      quantity: 1,
      variationId: null,
    });
    assert.equal(server.state.requests.at(-1).method, 'POST');
    assert.equal(server.state.requests.at(-1).pathname, '/web/v1/order/basket/item');
    assert.equal(server.state.basket.items.length, 2);

    const second = await addBasketItem(client, {
      productId: 10001,
      quantity: 2,
      variationId: 20001,
      isLight: true,
    });
    assert.equal(second.result.id, 503);
    assert.deepEqual(server.state.requests.at(-1).query, { light: 'true' });
    assert.deepEqual(server.state.requests.at(-1).body, {
      productId: 10001,
      quantity: 2,
      variationId: 20001,
    });
    assert.equal(server.state.basket.items.length, 3);

    const batch = await addBasketItemsBatch(client, {
      items: [{ productId: 10001, quantity: 1 }],
      type: 'default',
      isLight: false,
    });
    assert.equal(batch.response.status, 200);
    assert.deepEqual(server.state.requests.at(-1).body, {
      items: [{ productId: 10001, quantity: 1 }],
      type: 'default',
    });

    assert.equal(server.state.basket.items.length, 4);
    const removed = await deleteBasketItem(client, 502);
    assert.equal(removed.result.deleted, true);
    assert.equal(server.state.requests.at(-1).method, 'DELETE');
    assert.equal(server.state.requests.at(-1).pathname, '/web/v1/order/basket/item/502');
    assert.equal(server.state.basket.items.length, 3);

    const summary = await readBasketSummary(client);
    assert.equal(summary.response.status, 200);
    assert.equal(server.state.requests.at(-1).pathname, '/web/v1/order/basket/summary');
  });
});

test('shipping rates read/select, address read/select, delivery method selection', async () => {
  await withServer(async (server) => {
    const client = makeMockClient(server);

    const rates = await readShippingRates(client);
    assert.equal(rates.rates.rates.length, 2);
    assert.equal(server.state.requests.at(-1).method, 'GET');
    assert.equal(server.state.requests.at(-1).pathname, '/web/v1/order/basket/shipping-rates');

    const selection = await selectShippingRates(client, {
      rateId: 801,
      deliveryMethod: 'post',
      parcelId: 801,
    });
    assert.equal(selection.result.accepted, true);
    assert.equal(server.state.requests.at(-1).method, 'PUT');
    assert.deepEqual(server.state.requests.at(-1).body, {
      rateId: 801,
      deliveryMethod: 'post',
      parcelId: 801,
    });

    const addresses = await readAddresses(client);
    assert.equal(addresses.addresses.data[0].id, 401);

    const chosenAddress = await selectBasketAddress(client, 401);
    assert.deepEqual(chosenAddress.requestBody, { addressId: 401 });
    assert.equal(server.state.requests.at(-1).method, 'PUT');
    assert.equal(server.state.requests.at(-1).pathname, '/web/v1/order/basket/address');

    const chosenDelivery = await selectDeliveryMethod(client, 'post');
    assert.deepEqual(chosenDelivery.requestBody, { deliveryMethod: 'post' });
    assert.equal(server.state.requests.at(-1).pathname, '/web/v1/order/basket/delivery-method');
  });
});

test('factor creation/items/detail and invoice read wrappers match source field casing', async () => {
  await withServer(async (server) => {
    const client = makeMockClient(server);

    const created = await createFactor(client, { userId: 123, vendorId: 3001 });
    assert.equal(created.factorId, 9001);
    assert.deepEqual(created.requestBody, { userId: 123, vendorId: 3001 });
    assert.equal(server.state.requests.at(-1).method, 'POST');
    assert.equal(server.state.requests.at(-1).pathname, '/web/v1/order/factors');

    const added = await addFactorItems(client, {
      factorId: 9001,
      type: 'default',
      items: [{ quantity: 1, product_id: 10001, variation_id: 20001 }],
    });
    assert.equal(added.response.status, 200);
    assert.deepEqual(added.requestBody, {
      factorId: 9001,
      type: 'default',
      items: [{ quantity: 1, product_id: 10001, variation_id: 20001 }],
    });
    assert.equal(server.state.requests.at(-1).pathname, '/web/v1/order/factors/items');
    assert.deepEqual(Object.keys(added.requestBody.items[0]), ['quantity', 'product_id', 'variation_id']);

    const factor = await getFactor(client, 9001);
    assert.equal(factor.factor.id, 9001);
    assert.equal(factor.factor.status.code, FACTOR_STATUS.UNPAID);
    const factorSummary = summarizeFactor(factor.factor);
    assert.equal(factorSummary.statusName, 'UNPAID');
    assert.equal(factorSummary.orderId, 9002);
    assert.equal(factorSummary.totals.payableAmount, 250000);
    assert.equal(factorSummary.totals.deliveryGrand, 10000);
    assert.equal(server.state.requests.at(-1).pathname, '/web/v1/order/factors/9001');

    const sequential = await createFactorAndAddItems(client, {
      userId: 123,
      vendorId: 3001,
      items: [{ quantity: 1, product_id: 10001, variation_id: 20001 }],
    });
    assert.equal(sequential.factorId, 9001);

    const payable = await getPayableInvoices(client, { page: 1, perPage: 20 });
    assert.equal(payable.invoices.data[0].id, 7002);
    assert.deepEqual(server.state.requests.at(-1).query, { page: '1', perPage: '20' });
    assert.equal(server.state.requests.at(-1).pathname, '/web/v1/order/invoice/payable');

    const unpaid = await getUnpaidInvoices(client, { page: 1, perPage: 20 });
    assert.equal(unpaid.invoices.data[0].id, 7002);
    assert.equal(server.state.requests.at(-1).pathname, '/web/v1/order/invoice/unpaid');

    const invoice = await getInvoice(client, 7002);
    assert.equal(invoice.invoice.id, 7002);
    const invoiceSummary = summarizeInvoice(invoice.invoice);
    assert.equal(invoiceSummary.statusName, 'UNPAID');
    assert.equal(invoiceSummary.totals.payableAmount, 250000);
    assert.deepEqual(invoiceSummary.itemIds, [501]);

    const costs = extractCheckoutCosts(invoice.invoice);
    assert.equal(costs.productsGrand, 240000);
    assert.equal(costs.deliveryGrand, 10000);
    assert.equal(costs.totalGrand, 250000);
    assert.equal(costs.serviceFeeApplied, false);
    assert.equal(FACTOR_PAYMENT_METHOD.WALLET, 2);
  });
});

test('payment-driver discovery normalizes groups, types, IDs, fallback, and query', async () => {
  await withServer(async (server) => {
    const client = makeMockClient(server);
    const discovered = await discoverPaymentDrivers(client, 7002, { utm: 'research-lab' });
    assert.equal(discovered.response.status, 200);
    assert.deepEqual(
      discovered.normalized.main.map((driver) => [driver.id, driver.paymentType, driver.name]),
      [
        [DRIVER_IDS.WALLET, 'wallet', 'wallet'],
        [DRIVER_IDS.GATEWAY, 'cash', 'cash'],
        [DRIVER_IDS.VENDOR_BALANCE, 'vendor_balance', 'vendor_balance'],
      ],
    );
    assert.deepEqual(
      discovered.normalized.more.map((driver) => [driver.id, driver.paymentType, driver.name]),
      [[DRIVER_IDS.CREDIT, 'payLines', 'payLines']],
    );
    assert.equal(discovered.flat.length, 4);
    assert.equal(discovered.flat[0].placement, 'main');
    assert.equal(discovered.flat[0].order, 0);
    assert.equal(server.state.requests.at(-1).pathname, '/web/v1/order/invoice/7002/payment-drivers');
    assert.deepEqual(server.state.requests.at(-1).query, { utm: 'research-lab' });

    const direct = normalizePaymentDrivers(MOCK_FIXTURES.drivers);
    assert.equal(findDriverById(MOCK_FIXTURES.drivers, 2).paymentType, PAYMENT_TYPES.WALLET);
    assert.equal(flattenPaymentDrivers(direct).length, 4);
    assert.equal(normalizeDriver({ id: 1001 }, 'main', 4).paymentType, 'gold');
    assert.equal(normalizeDriver({ id: 999 }, 'modal', 1).paymentType, 'other');

    const fallback = applyPaymentDriverFallback({}, { isPaymentMethodsError: true });
    assert.equal(fallback.main.length, 1);
    assert.equal(fallback.main[0].id, 1);
    assert.equal(fallback.main[0].paymentType, 'cash');
  });
});

test('payment amount selection and internal payment payload builder cover wallet and other methods', () => {
  const cart = { id: 7002, payableAmount: 250000 };
  assert.equal(
    selectPaymentAmount({ cart, credit: { total: 300000 }, paymentType: PAYMENT_TYPES.WALLET }),
    250000,
  );
  assert.equal(
    selectPaymentAmount({ cart, credit: { total: 100000 }, paymentType: PAYMENT_TYPES.WALLET }),
    100000,
  );
  assert.equal(
    selectPaymentAmount({
      cart,
      paymentType: PAYMENT_TYPES.WALLET,
      hasUserBarghmanMethod: true,
      barghmanBalance: 80000,
    }),
    80000,
  );
  assert.equal(
    selectPaymentAmount({ cart, vendorBalance: 70000, paymentType: PAYMENT_TYPES.VENDOR_BALANCE }),
    70000,
  );
  assert.equal(selectPaymentAmount({ cart, goldSellRial: 60000, paymentType: PAYMENT_TYPES.GOLD }), 60000);
  assert.equal(
    selectPaymentAmount({
      cart,
      paymentType: PAYMENT_TYPES.SALAMPAY,
      activeProviderOption: { creditUsage: { utilizedCreditAmount: 120000 } },
    }),
    120000,
  );
  assert.equal(
    selectPaymentAmount({
      cart,
      barghmanBalanceInstallment: 40000,
      paymentType: PAYMENT_TYPES.BARGHMAN_INSTALLMENT,
    }),
    40000,
  );

  assert.deepEqual(
    buildInternalPaymentBody({
      cart,
      amount: 250000,
      paymentType: PAYMENT_TYPES.WALLET,
    }),
    { payDrivers: { wallet: { amount: 250000 } }, invoiceId: 7002 },
  );

  assert.deepEqual(
    buildInternalPaymentBody({
      cart,
      amount: 100000,
      serviceFee: { applied: true, amount: 5000 },
      paymentType: PAYMENT_TYPES.WALLET,
      callback: 'https://basalam.com/cart/payment/result?userId=123',
    }),
    {
      payDrivers: {
        onlinePayment: { amount: 150000 },
        wallet: { amount: 100000 },
      },
      invoiceId: 7002,
      service_fee: { applied: true, amount: 5000 },
      callback: 'https://basalam.com/cart/payment/result?userId=123',
    },
  );

  assert.deepEqual(
    buildInternalPaymentBody({
      cart,
      amount: 100000,
      paymentType: PAYMENT_TYPES.VENDOR_BALANCE,
    }),
    {
      payDrivers: {
        vendor_balance: { amount: 100000 },
        onlinePayment: { amount: 150000 },
      },
      invoiceId: 7002,
    },
  );

  assert.deepEqual(
    buildInternalPaymentBody({ cart, amount: 0, paymentType: PAYMENT_TYPES.CASH }),
    { payDrivers: { onlinePayment: { amount: 250000 } }, invoiceId: 7002 },
  );

  assert.deepEqual(
    buildInternalPaymentBody({
      cart,
      amount: 100000,
      paymentType: PAYMENT_TYPES.GOLD,
    }),
    {
      payDrivers: { onlinePayment: { amount: 150000 }, wallet: { amount: 100000 } },
      invoiceId: 7002,
    },
  );

  assert.deepEqual(
    buildInternalPaymentBody({
      cart,
      amount: 50000,
      paymentType: PAYMENT_TYPES.BARGHMAN_INSTALLMENT,
    }),
    {
      payDrivers: { onlinePayment: { amount: 200000 }, wallet: { amount: 50000 } },
      invoiceId: 7002,
    },
  );

  assert.deepEqual(
    buildInternalPaymentBody({
      cart,
      amount: 120000,
      paymentType: PAYMENT_TYPES.SALAMPAY,
      activeProviderOption: { code: 'SP1' },
    }),
    {
      payDrivers: { payLines: { amount: 250000, optionCode: 'SP1' } },
      invoiceId: 7002,
      optionCode: 'SP1',
    },
  );

  assert.deepEqual(
    buildInternalPaymentBody({
      cart,
      amount: 250000,
      paymentType: PAYMENT_TYPES.OTHER,
      otherMethodOptions: { id: 55, name: 'custom-driver' },
    }),
    {
      payDrivers: { onlinePayment: { amount: 250000, optionCode: '55' } },
      invoiceId: 7002,
      optionCode: 'custom-driver',
    },
  );

  assert.deepEqual(
    buildInternalPaymentBody({ cart, amount: 250000, paymentType: PAYMENT_TYPES.AZKI }),
    {
      payDrivers: { azki: { amount: 250000, optionCode: 'azki' } },
      invoiceId: 7002,
      optionCode: 'azki',
    },
  );

  assert.equal(
    buildPaymentResultCallback({ scope: 'cart', surface: 'web', userId: 123 }),
    'https://basalam.com/cart/payment/result?userId=123',
  );
  assert.equal(
    buildPaymentResultCallback({ scope: 'factor', surface: 'ios', userId: 123, vendorOwnerHashId: 'hash' }),
    'https://basalam.com/account/chats/factor/payment/result/ios?userId=123&identifier=hash',
  );
  assert.equal(
    buildPaymentResultCallback({ scope: 'cart', surface: 'app', userId: 123 }),
    'https://basalam.com/cart/payment/result/app?userId=123',
  );
});

test('internal invoice payment strips invoiceId; factor payment keeps body as-is; mock captures both', async () => {
  await withServer(async (server) => {
    const client = makeMockClient(server);
    const cart = MOCK_FIXTURES.invoice;
    const callback = buildPaymentResultCallback({ scope: 'cart', surface: 'web', userId: 123 });
    const body = buildInternalPaymentBody({
      cart,
      amount: 250000,
      paymentType: PAYMENT_TYPES.WALLET,
      callback,
    });
    assert.equal(body.invoiceId, 7002);

    const invoicePayment = await payInternalInvoice(client, { invoiceId: 7002, body });
    assert.equal(invoicePayment.response.status, 200);
    assert.equal(invoicePayment.url.includes('cart/payment/result'), true);
    assert.equal('invoiceId' in invoicePayment.sentBody, false);
    const invoiceRequest = server.state.requests.at(-1);
    assert.equal(invoiceRequest.method, 'POST');
    assert.equal(invoiceRequest.pathname, '/web/v1/order/invoice/7002/payment');
    assert.equal('invoiceId' in invoiceRequest.body, false);
    assert.deepEqual(invoiceRequest.body.payDrivers, { wallet: { amount: 250000 } });
    assert.equal(invoiceRequest.body.callback, callback);
    assert.equal(server.state.paymentCalls.at(-1).scope, 'invoice');
    assert.equal(server.state.paymentCalls.at(-1).invoiceId, 7002);

    const factor = MOCK_FIXTURES.factor;
    const factorCallback = buildPaymentResultCallback({
      scope: 'factor',
      surface: 'web',
      userId: 123,
      vendorOwnerHashId: factor.order.vendors[0].owner.hashId,
    });
    const factorBody = buildInternalPaymentBody({
      cart: factor.order,
      amount: 250000,
      paymentType: PAYMENT_TYPES.WALLET,
      callback: factorCallback,
    });
    const factorPayment = await payInternalFactor(client, { factorId: 9001, body: factorBody });
    assert.equal(factorPayment.response.status, 200);
    assert.equal(factorPayment.url.includes('/account/chats/factor/payment/result'), true);
    const factorRequest = server.state.requests.at(-1);
    assert.equal(factorRequest.method, 'POST');
    assert.equal(factorRequest.pathname, '/web/v1/order/factors/9001/payment');
    assert.equal(factorRequest.body.invoiceId, 9002);
    assert.equal(factorRequest.body.callback.includes('identifier=mock-vendor-owner-hash'), true);
    assert.equal(server.state.paymentCalls.at(-1).scope, 'factor');
    assert.equal(server.state.paymentCalls.at(-1).factorId, 9001);
  });
});

test('official payment schema mock, wallet balance mock, and Spend Credit mock remain mock-only', async () => {
  await withServer(async (server) => {
    const client = makeMockClient(server);

    assert.throws(() => buildOfficialPaymentRequest({ payDrivers: { x: { amount: -1 } }, callback: 'c' }), TypeError);
    assert.throws(
      () => buildOfficialPaymentRequest({ payDrivers: { x: { amount: 1, option_code: 'x' } }, callback: 'c' }),
      TypeError,
    );
    const officialBody = buildOfficialPaymentRequest({
      payDrivers: { mock_driver: { amount: 250000, option_code: 'mock' } },
      callback: 'https://mock.invalid/payment/callback',
      optionCode: 'mock',
    });
    assert.deepEqual(officialBody, {
      pay_drivers: { mock_driver: { amount: 250000, option_code: 'mock' } },
      callback: 'https://mock.invalid/payment/callback',
      option_code: 'mock',
    });
    const officialPayment = await payOfficialInvoice(client, { invoiceId: 7002, body: officialBody });
    assert.equal(officialPayment.response.status, 200);
    assert.equal(officialPayment.result.url.includes('official/payment/callback'), true);
    assert.equal(server.state.requests.at(-1).pathname, '/v1/invoices/7002/payments');
    assert.equal(server.state.requests.at(-1).body.pay_drivers.mock_driver.amount, 250000);
    assert.equal(server.state.paymentCalls.at(-1).scope, 'official');

    const balanceBody = buildOfficialBalanceRequest({
      filters: [{ cash: true, settleable: true, vendor: false, customer: true, gold: false, salam_tamin: false }],
    });
    assert.equal(balanceBody.filters.length, 1);
    assert.throws(() => buildOfficialBalanceRequest({ filters: [{ wallet: true }] }), TypeError);
    const balance = await readOfficialWalletBalance(client, {
      userId: 123,
      filters: balanceBody.filters,
    });
    assert.deepEqual(balance.balances, [300000, 50000]);
    assert.equal(server.state.requests.at(-1).method, 'POST');
    assert.equal(server.state.requests.at(-1).pathname, '/v1/users/123/balance');

    const spendBody = buildOfficialSpendCreditRequest(SPEND_CREDIT_MOCK_EXAMPLE.request);
    assert.deepEqual(spendBody, SPEND_CREDIT_MOCK_EXAMPLE.request);
    assert.throws(
      () => buildOfficialSpendCreditRequest({ reason_id: 1, amount: 100, description: 'x' }),
      TypeError,
    );
    assert.throws(
      () => buildOfficialSpendCreditRequest({ reference_id: 1, amount: 0, description: 'x' }),
      TypeError,
    );
    assert.throws(
      () =>
        buildOfficialSpendCreditRequest({
          reference_id: 1,
          amount: 100,
          description: 'x',
          references: { order_id: 'not-int' },
        }),
      TypeError,
    );
    const spend = await spendCreditMockOnly(client, {
      userId: 123,
      request: SPEND_CREDIT_MOCK_EXAMPLE.request,
    });
    assert.equal(spend.response.status, 200);
    assert.equal(spend.result.id, 424242);
    assert.equal(spend.result.amount, 10000);
    assert.equal(server.state.requests.at(-1).pathname, '/v1/users/123/expenses');
    assert.equal(server.state.requests.at(-1).body.references.order_id, 456);
    assert.match(SPEND_CREDIT_MOCK_EXAMPLE.note, /NOT claimed/);
    assert.match(SPEND_CREDIT_DOCUMENTED_FACTS.safety, /No real account call/);
  });
});

test('official read helpers and order verification fields work against mock fixtures', async () => {
  await withServer(async (server) => {
    const client = makeMockClient(server);

    const officialBasket = await readOfficialBasket(client, { refresh: true, sourcePage: 'basket' });
    assert.equal(officialBasket.basket.id, 7001);
    assert.equal(officialBasket.basket.item_count, 1);
    assert.equal(officialBasket.basket.delivery_method, 'post');
    assert.equal(server.state.requests.at(-1).pathname, '/v1/baskets');
    assert.deepEqual(server.state.requests.at(-1).query, { refresh: 'true', source_page: 'basket' });

    const internalBasket = await readBasket(client);
    const comparison = compareInternalAndOfficialBasket(internalBasket.basket, officialBasket.basket);
    assert.equal(comparison.sameId, true);
    assert.equal(comparison.sameTotalGrand, true);
    assert.equal(comparison.internalHasPayableAmount, true);
    assert.equal(comparison.officialHasPayableAmount, false);
    assert.equal(comparison.casingDifference.internalKeysObserved.includes('payableAmount'), true);

    const payable = await readOfficialPayableInvoices(client, { page: 1, perPage: 20 });
    assert.equal(payable.invoices.data[0].id, 7002);
    assert.deepEqual(server.state.requests.at(-1).query, { page: '1', per_page: '20' });

    const unpaid = await readOfficialUnpaidInvoices(client, { page: 1, per_page: 20 });
    assert.equal(unpaid.invoices.data[0].status, 'unpaid');

    const list = await readOfficialCustomerOrders(client, {});
    assert.equal(list.orders.data.length, 1);
    const listSummary = inspectOrderVerificationFields(list.orders.data[0]);
    assert.equal(listSummary.hasPaidAt, true);
    assert.equal(listSummary.hasAmount, true);
    assert.equal(listSummary.amount, 250000);

    const detail = await readOfficialCustomerOrder(client, 8001);
    assert.equal(detail.order.id, 8001);
    const detailSummary = inspectOrderVerificationFields(detail.order);
    assert.equal(detailSummary.paidAtFieldCanIndicateFinalized, true);
    assert.equal(server.state.requests.at(-1).pathname, '/v1/customer-orders/8001');

    const methods = await readOfficialPayMethods(client);
    assert.equal(methods.methods.data.length, 1);
    assert.deepEqual(server.state.requests.at(-1).query, { include_disabled: 'false' });
  });
});

test('auth helpers expose presence only and logger redacts secrets recursively', () => {
  const env = fakeEnv();
  const description = describeAuth(env);
  assert.deepEqual(description, {
    bearerTokenPresent: true,
    cookiePresent: true,
    csrfTokenPresent: true,
    userIdConfigured: false,
  });
  const descriptionText = JSON.stringify(description);
  assert.equal(descriptionText.includes(FAKE_TOKEN), false);
  assert.equal(descriptionText.includes(FAKE_COOKIE), false);
  assert.equal(descriptionText.includes(FAKE_CSRF), false);

  const authHeaders = getAuthHeaders(env);
  assert.equal(authHeaders.Authorization, `Bearer ${FAKE_TOKEN}`);
  assert.equal(authHeaders.Cookie, FAKE_COOKIE);
  assert.equal(authHeaders['X-CSRF-Token'], FAKE_CSRF);

  const redactedHeaders = redactHeaders({
    Authorization: `Bearer ${FAKE_TOKEN}`,
    Cookie: FAKE_COOKIE,
    'Set-Cookie': 'session=secret-value; HttpOnly',
    'X-CSRF-Token': FAKE_CSRF,
    Accept: 'application/json',
  });
  assert.equal(redactedHeaders.Authorization, '[REDACTED]');
  assert.equal(redactedHeaders.Cookie, '[REDACTED]');
  assert.equal(redactedHeaders['Set-Cookie'], '[REDACTED]');
  assert.equal(redactedHeaders['X-CSRF-Token'], '[REDACTED]');
  assert.equal(redactedHeaders.Accept, 'application/json');

  const redacted = redactObject({
    authorization: 'Bearer abc.def.ghi',
    nested: { cookie: 'a=b', secret: 'shh', normal: 'kept' },
    list: [{ token: 'abc' }],
  });
  assert.deepEqual(redacted, {
    authorization: '[REDACTED]',
    nested: { cookie: '[REDACTED]', secret: '[REDACTED]', normal: 'kept' },
    list: [{ token: '[REDACTED]' }],
  });

  const redactedUrl = redactUrl('https://example.test/path?token=abc&password=xyz&refresh=true');
  assert.equal(redactedUrl.includes('abc'), false);
  assert.equal(redactedUrl.includes('xyz'), false);
  assert.equal(redactedUrl.includes('refresh=true'), true);
  assert.equal(redactString('Bearer abcdef.ghi.jkl and eyJabc.def.ghi'), 'Bearer [REDACTED] and [REDACTED_JWT]');

  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'basalam-lab-test-'));
  try {
    const out = path.join(tmpDir, 'result.json');
    writeResults(out, { token: 'secret-token', safe: 'value' });
    const written = fs.readFileSync(out, 'utf8');
    assert.equal(written.includes('secret-token'), false);
    assert.equal(written.includes('[REDACTED]'), true);
    assert.equal(written.includes('value'), true);
  } finally {
    fs.rmSync(tmpDir, { recursive: true, force: true });
  }
});
