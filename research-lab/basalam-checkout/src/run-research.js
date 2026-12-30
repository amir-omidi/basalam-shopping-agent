import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { createHttpClient, resolveResearchMode, SafetyError } from './common/http-client.js';
import { describeAuth, hasLiveCredentials } from './common/auth.js';
import { logLine, writeResults } from './common/logger.js';
import {
  readBasket,
  readBasketSummary,
  addBasketItem,
  deleteBasketItem,
  readShippingRates,
  selectShippingRates,
  readAddresses,
  selectBasketAddress,
  selectDeliveryMethod,
  compareInternalAndOfficialBasket,
  BASKET_CLASSIFICATION,
  BASKET_SERVER_BEHAVIOR_NOTES,
} from './basket/basket-research.js';
import {
  createFactor,
  addFactorItems,
  getFactor,
  getPayableInvoices,
  getUnpaidInvoices,
  getInvoice,
  summarizeFactor,
  summarizeInvoice,
  CHECKOUT_CLASSIFICATION,
  CHECKOUT_OBJECT_DISTINCTIONS,
  UNVERIFIED_CHECKOUT_TRANSITIONS,
} from './invoice/invoice-research.js';
import {
  buildInternalPaymentBody,
  selectPaymentAmount,
  buildPaymentResultCallback,
  discoverPaymentDrivers,
  payInternalInvoice,
  payInternalFactor,
  buildOfficialPaymentRequest,
  payOfficialInvoice,
  readOfficialWalletBalance,
  spendCreditMockOnly,
  SPEND_CREDIT_MOCK_EXAMPLE,
  SPEND_CREDIT_DOCUMENTED_FACTS,
  OFFICIAL_PAYMENT_CONTRACT,
  PAYMENT_CLASSIFICATION,
  PAYMENT_TYPES,
} from './payment/payment-research.js';
import {
  readOfficialBasket,
  readOfficialPayableInvoices,
  readOfficialUnpaidInvoices,
  readOfficialCustomerOrders,
  readOfficialCustomerOrder,
  readOfficialPayMethods,
  inspectOrderVerificationFields,
  OFFICIAL_ORDER_VERIFICATION_NOTES,
} from './common/official-api.js';
import { startMockServer } from './mock/mock-server.js';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const LAB_ROOT = path.resolve(__dirname, '..');

async function runMockResearch() {
  const server = await startMockServer();
  const env = {
    RESEARCH_MODE: 'mock',
    BASALAM_BEARER_TOKEN: 'mock-only-fake-token-not-real',
    BASALAM_COOKIE: 'mock_session=mock-only-fake-cookie',
  };
  const client = createHttpClient({ mode: 'mock', mockBaseUrl: server.baseUrl, env });
  const operations = [];

  const record = (operation, evidence, summary) => {
    operations.push({ operation, evidence, summary });
  };

  try {
    const basketRead = await readBasket(client, { refresh: true, source_page: 'basket' });
    record('basket.read', 'MOCK TEST RESULT', basketRead.summary);

    const officialBasketRead = await readOfficialBasket(client, { refresh: false });
    record('official.basket.read', 'MOCK TEST RESULT', {
      comparison: compareInternalAndOfficialBasket(basketRead.basket, officialBasketRead.basket),
    });

    const addresses = await readAddresses(client);
    record('basket.address.read', 'MOCK TEST RESULT', {
      addressIds: (addresses.addresses?.data ?? []).map((entry) => entry.id),
    });

    const shippingRates = await readShippingRates(client);
    record('basket.shippingRates.read', 'MOCK TEST RESULT', {
      rateIds: (shippingRates.rates?.rates ?? []).map((rate) => rate.id),
    });

    const shippingSelection = await selectShippingRates(client, { rateId: 801, deliveryMethod: 'post' });
    record('basket.shippingRates.select', 'MOCK TEST RESULT', shippingSelection.result);

    const addressSelection = await selectBasketAddress(client, 401);
    record('basket.address.select', 'MOCK TEST RESULT', addressSelection.result);

    const deliverySelection = await selectDeliveryMethod(client, 'post');
    record('basket.deliveryMethod.select', 'MOCK TEST RESULT', deliverySelection.result);

    const added = await addBasketItem(client, {
      productId: 10001,
      quantity: 2,
      variationId: 20001,
      isLight: false,
    });
    record('basket.add', 'MOCK TEST RESULT', {
      addedItemId: added.result?.id ?? null,
      requestBody: added.requestBody,
      query: added.response.record.url.includes('light=false') ? { light: 'false' } : null,
    });

    const basketAfterAdd = await readBasket(client);
    record('basket.read.afterMockAdd', 'MOCK TEST RESULT', basketAfterAdd.summary);

    const deleted = await deleteBasketItem(client, added.result.id);
    record('basket.item.delete', 'MOCK TEST RESULT', deleted.result);

    const factorCreated = await createFactor(client, { userId: 123, vendorId: 3001 });
    record('factor.create', 'MOCK TEST RESULT', {
      factorId: factorCreated.factorId,
      requestBody: factorCreated.requestBody,
    });

    const factorItems = await addFactorItems(client, {
      factorId: factorCreated.factorId,
      items: [{ quantity: 1, product_id: 10001, variation_id: 20001 }],
      type: 'default',
    });
    record('factor.items.add', 'MOCK TEST RESULT', {
      requestBody: factorItems.requestBody,
      factor: summarizeFactor(factorItems.result),
    });

    const factorRead = await getFactor(client, factorCreated.factorId);
    record('factor.get', 'MOCK TEST RESULT', summarizeFactor(factorRead.factor));

    const payable = await getPayableInvoices(client, { page: 1, perPage: 20 });
    record('invoice.payable.read', 'MOCK TEST RESULT', {
      ids: (payable.invoices?.data ?? []).map((invoice) => invoice.id),
    });

    const unpaid = await getUnpaidInvoices(client, { page: 1, perPage: 20 });
    record('invoice.unpaid.read', 'MOCK TEST RESULT', {
      ids: (unpaid.invoices?.data ?? []).map((invoice) => invoice.id),
    });

    const invoiceRead = await getInvoice(client, 7002);
    record('invoice.get', 'MOCK TEST RESULT', summarizeInvoice(invoiceRead.invoice));

    const drivers = await discoverPaymentDrivers(client, 7002, { utm: 'research-lab' });
    record('invoice.paymentDrivers.read', 'MOCK TEST RESULT', {
      main: drivers.normalized.main.map((driver) => ({
        id: driver.id,
        paymentType: driver.paymentType,
        name: driver.name,
      })),
      more: drivers.normalized.more.map((driver) => ({
        id: driver.id,
        paymentType: driver.paymentType,
        name: driver.name,
      })),
    });

    const cart = invoiceRead.invoice;
    const walletAmount = selectPaymentAmount({
      cart,
      credit: { total: 300000 },
      paymentType: PAYMENT_TYPES.WALLET,
    });
    const walletCallback = buildPaymentResultCallback({ scope: 'cart', surface: 'web', userId: 123 });
    const paymentBody = buildInternalPaymentBody({
      cart,
      amount: walletAmount,
      serviceFee: cart.serviceFee,
      paymentType: PAYMENT_TYPES.WALLET,
      callback: walletCallback,
    });
    const invoicePayment = await payInternalInvoice(client, { invoiceId: cart.id, body: paymentBody });
    record('invoice.payment.internal', 'MOCK TEST RESULT', {
      walletAmount,
      callback: paymentCallbackSummary(walletCallback),
      sentBody: invoicePayment.sentBody,
      returnedUrl: invoicePayment.url,
    });

    const partialCart = { ...cart, payableAmount: 250000 };
    const partialAmount = selectPaymentAmount({
      cart: partialCart,
      credit: { total: 100000 },
      paymentType: PAYMENT_TYPES.WALLET,
    });
    const partialBody = buildInternalPaymentBody({
      cart: partialCart,
      amount: partialAmount,
      serviceFee: { applied: true, amount: 5000 },
      paymentType: PAYMENT_TYPES.WALLET,
      callback: walletCallback,
    });
    record('payment.builder.walletPartialMock', 'MOCK TEST RESULT', {
      payableAmount: partialCart.payableAmount,
      walletAmount: partialAmount,
      body: partialBody,
    });

    const factorCart = factorRead.factor.order;
    const factorWalletAmount = selectPaymentAmount({
      cart: factorCart,
      credit: { total: 300000 },
      paymentType: PAYMENT_TYPES.WALLET,
    });
    const factorCallback = buildPaymentResultCallback({
      scope: 'factor',
      surface: 'web',
      userId: 123,
      vendorOwnerHashId: factorCart.vendors?.[0]?.owner?.hashId,
    });
    const factorPaymentBody = buildInternalPaymentBody({
      cart: factorCart,
      amount: factorWalletAmount,
      serviceFee: factorCart.serviceFee,
      paymentType: PAYMENT_TYPES.WALLET,
      callback: factorCallback,
    });
    const factorPayment = await payInternalFactor(client, {
      factorId: factorRead.factor.id,
      body: factorPaymentBody,
    });
    record('factor.payment.internal', 'MOCK TEST RESULT', {
      factorId: factorRead.factor.id,
      sentBody: factorPayment.sentBody,
      returnedUrl: factorPayment.url,
    });

    const officialBasket = await readOfficialBasket(client, { refresh: true, sourcePage: 'basket' });
    record('official.basket.read.example', 'MOCK TEST RESULT', {
      id: officialBasket.basket.id,
      itemCount: officialBasket.basket.item_count,
    });

    const officialPayable = await readOfficialPayableInvoices(client, { page: 1, perPage: 20 });
    record('official.invoice.payable.read', 'MOCK TEST RESULT', {
      ids: (officialPayable.invoices?.data ?? []).map((invoice) => invoice.id),
    });

    const officialUnpaid = await readOfficialUnpaidInvoices(client, { page: 1, per_page: 20 });
    record('official.invoice.unpaid.read', 'MOCK TEST RESULT', {
      ids: (officialUnpaid.invoices?.data ?? []).map((invoice) => invoice.id),
    });

    // The official schema only defines pay_drivers as map<string, PaymentDriver>;
    // it does NOT document a wallet driver key. Use a clearly synthetic key here
    // to test only the documented envelope/schema, not to assert wallet mapping.
    const officialPaymentBody = buildOfficialPaymentRequest({
      payDrivers: {
        mock_driver: { amount: 250000, option_code: 'mock' },
      },
      callback: 'https://mock.invalid/payment/callback',
      optionCode: 'mock',
    });
    const officialPayment = await payOfficialInvoice(client, {
      invoiceId: 7002,
      body: officialPaymentBody,
    });
    record('official.invoice.payment.schemaMock', 'MOCK TEST RESULT', {
      note: 'Synthetic pay_drivers key mock_driver only; no claim about the official wallet driver key.',
      requestBody: officialPaymentBody,
      response: officialPayment.result,
    });

    const balance = await readOfficialWalletBalance(client, {
      userId: 123,
      filters: [{ cash: true, settleable: true, vendor: false, customer: true, gold: false, salam_tamin: false }],
    });
    record('official.wallet.balance', 'MOCK TEST RESULT', {
      requestBody: balance.requestBody,
      balances: balance.balances,
      note: 'Unit/order meanings of the array<int> are UNVERIFIED.',
    });

    const spend = await spendCreditMockOnly(client, {
      userId: SPEND_CREDIT_MOCK_EXAMPLE.userId,
      request: SPEND_CREDIT_MOCK_EXAMPLE.request,
    });
    record('official.wallet.spendCredit', 'MOCK TEST RESULT', {
      note: SPEND_CREDIT_MOCK_EXAMPLE.note,
      requestBody: spend.requestBody,
      responseSummary: {
        id: spend.result?.id ?? null,
        amount: spend.result?.amount ?? null,
        reference_id: spend.result?.reference_id ?? null,
      },
    });

    const orders = await readOfficialCustomerOrders(client, {});
    const orderDetail = await readOfficialCustomerOrder(client, 8001);
    record('official.customerOrders.read', 'MOCK TEST RESULT', {
      listCount: Array.isArray(orders.orders?.data) ? orders.orders.data.length : null,
      firstSummary: inspectOrderVerificationFields(orders.orders?.data?.[0] ?? {}),
      detail: inspectOrderVerificationFields(orderDetail.order),
    });

    const payMethods = await readOfficialPayMethods(client, { includeDisabled: false });
    record('official.payMethods.read', 'MOCK TEST RESULT', {
      methodCount: Array.isArray(payMethods.methods?.data) ? payMethods.methods.data.length : null,
    });

    const resultPath = path.join(LAB_ROOT, 'results', 'mock-research-results.json');
    const payload = {
      lab: 'basalam-checkout-research',
      mode: 'mock',
      generatedAt: new Date().toISOString(),
      nodeVersion: process.version,
      disclaimer:
        'All network exchanges in this file went to the local 127.0.0.1 mock server. No live Basalam API call was made.',
      classifications: {
        basket: BASKET_CLASSIFICATION,
        checkout: CHECKOUT_CLASSIFICATION,
        payment: PAYMENT_CLASSIFICATION,
        overall: 'PARTIALLY FEASIBLE',
      },
      operations,
      documentedContractsAndGaps: {
        basketServerBehavior: BASKET_SERVER_BEHAVIOR_NOTES,
        checkoutDistinctions: CHECKOUT_OBJECT_DISTINCTIONS,
        unverifiedTransitions: UNVERIFIED_CHECKOUT_TRANSITIONS,
        officialPayment: OFFICIAL_PAYMENT_CONTRACT,
        spendCredit: SPEND_CREDIT_DOCUMENTED_FACTS,
        orderVerification: OFFICIAL_ORDER_VERIFICATION_NOTES,
      },
      redactionCheck: {
        syntheticAuthLeaked: JSON.stringify(client.records).includes('mock-only-fake-token-not-real'),
        syntheticSessionValueLeaked: JSON.stringify(client.records).includes('mock-only-fake-cookie'),
      },
      exchangeCount: client.records.length,
      exchanges: client.records,
    };
    writeResults(resultPath, payload);
    logLine('mock research completed', {
      resultPath,
      exchangeCount: client.records.length,
      operationCount: operations.length,
    });
    if (payload.redactionCheck.syntheticAuthLeaked || payload.redactionCheck.syntheticSessionValueLeaked) {
      throw new Error('Redaction check failed: synthetic credential appeared in records');
    }
    return payload;
  } finally {
    await server.close();
  }
}

function paymentCallbackSummary(callback) {
  const url = new URL(callback);
  return { origin: url.origin, pathname: url.pathname, query: Object.fromEntries(url.searchParams.entries()) };
}

async function runLiveReadOnly() {
  const mode = resolveResearchMode(process.env);
  if (mode !== 'live-read-only') throw new SafetyError('INVALID_MODE', 'runLiveReadOnly requires live-read-only mode.');
  const authDescription = describeAuth(process.env);
  const resultPath = path.join(LAB_ROOT, 'results', 'live-read-only-results.json');

  if (!hasLiveCredentials(process.env)) {
    const payload = {
      lab: 'basalam-checkout-research',
      mode,
      generatedAt: new Date().toISOString(),
      status: 'SKIPPED_MISSING_CREDENTIALS',
      authDescription,
      note: 'No live network request was attempted. Provide credentials only via environment variables for an authorized read-only run.',
      attemptedOperations: [],
    };
    writeResults(resultPath, payload);
    logLine('live-read-only skipped: missing credentials', { authDescription, resultPath });
    return payload;
  }

  const client = createHttpClient({ mode, env: process.env });
  const results = [];
  const safeOperations = [
    ['basket.read', () => readBasket(client, { refresh: false })],
    ['basket.summary', () => readBasketSummary(client)],
    ['basket.shippingRates.read', () => readShippingRates(client)],
    ['basket.address.read', () => readAddresses(client)],
    ['invoice.payable.read', () => getPayableInvoices(client, { page: 1, perPage: 20 })],
    ['invoice.unpaid.read', () => getUnpaidInvoices(client, { page: 1, perPage: 20 })],
    ['official.basket.read', () => readOfficialBasket(client, { refresh: false })],
    ['official.invoice.payable.read', () => readOfficialPayableInvoices(client, { page: 1, perPage: 20 })],
    ['official.invoice.unpaid.read', () => readOfficialUnpaidInvoices(client, { page: 1, per_page: 20 })],
    ['official.customerOrders.read', () => readOfficialCustomerOrders(client, {})],
    ['official.payMethods.read', () => readOfficialPayMethods(client, { includeDisabled: false })],
  ];

  for (const [name, run] of safeOperations) {
    try {
      const value = await run();
      results.push({
        operation: name,
        status: value?.response?.status ?? null,
        evidence: 'LIVE READ-ONLY RESULT',
      });
    } catch (error) {
      results.push({
        operation: name,
        status: 'ERROR',
        errorCode: error?.code ?? error?.name ?? 'ERROR',
        errorMessage: error?.message ?? String(error),
      });
    }
  }

  const payload = {
    lab: 'basalam-checkout-research',
    mode,
    generatedAt: new Date().toISOString(),
    authDescription,
    note: 'Only GET endpoints were attempted by this runner. POST/PUT/PATCH/DELETE are hard-blocked by the client.',
    results,
    exchangeCount: client.records.length,
  };
  writeResults(resultPath, payload);
  logLine('live-read-only run completed', { resultPath, resultCount: results.length });
  return payload;
}

async function main() {
  const mode = resolveResearchMode(process.env);
  if (mode === 'mock') {
    await runMockResearch();
  } else {
    await runLiveReadOnly();
  }
}

main().catch((error) => {
  console.error(`[research-lab] failed: ${error?.code || error?.name || 'ERROR'}: ${error?.message || error}`);
  process.exitCode = 1;
});
