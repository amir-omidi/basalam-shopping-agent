// Track C: wallet payment / driver / Spend Credit research helpers.
// Payment payload constructors mirror source-observed frontend logic.
// Every live POST is rejected by http-client; mock tests use the local server only.

export const PAYMENT_TYPES = Object.freeze({
  AZKI: 'azki',
  CASH: 'cash',
  GOLD: 'gold',
  TARA: 'tara',
  OTHER: 'other',
  WALLET: 'wallet',
  DIGIPAY: 'digipay',
  SALAMPAY: 'payLines',
  KALABARG: 'kalabarg',
  TOROBPAY: 'torobpay',
  CARD_TRANSFER: 'cardTransfer',
  VENDOR_BALANCE: 'vendor_balance',
  BARGHMAN_INSTALLMENT: 'barghmanInstallment',
});

export const DRIVER_IDS = Object.freeze({
  GATEWAY: 1,
  WALLET: 2,
  CREDIT: 7,
  VENDOR_BALANCE: 8,
  NASIBA: 10,
  MEGA_CART_PARSIAN: 11,
  TOP: 12,
  KALABARG: 13,
  AZKI: 20,
  TARA: 22,
  DIGIPAY: 23,
  TOROBPAY: 24,
  CARD_TRANSFER: 1000,
  GOLD: 1001,
});

const DRIVER_ID_TO_PAYMENT_TYPE = Object.freeze({
  20: PAYMENT_TYPES.AZKI,
  22: PAYMENT_TYPES.TARA,
  1001: PAYMENT_TYPES.GOLD,
  1: PAYMENT_TYPES.CASH,
  2: PAYMENT_TYPES.WALLET,
  7: PAYMENT_TYPES.SALAMPAY,
  23: PAYMENT_TYPES.DIGIPAY,
  13: PAYMENT_TYPES.KALABARG,
  24: PAYMENT_TYPES.TOROBPAY,
  1000: PAYMENT_TYPES.CARD_TRANSFER,
  8: PAYMENT_TYPES.VENDOR_BALANCE,
});

const DRIVER_ID_TO_NAME = Object.freeze({
  12: 'top',
  10: 'nasiba',
  20: 'azki',
  22: 'tara',
  1001: 'gold',
  1: 'cash',
  2: 'wallet',
  7: 'payLines',
  23: 'digipay',
  13: 'kalabarg',
  24: 'torobpay',
  11: 'mega_cart_parsian',
  1000: 'cardTransfer',
  8: 'vendor_balance',
});

export const PAYMENT_CLASSIFICATION = Object.freeze({
  internalEndpoint: 'SOURCE_OBSERVED_BUT_UNDOCUMENTED',
  walletPayload: 'SOURCE_OBSERVED_BUT_UNDOCUMENTED',
  mockEvidence: 'MOCK_TESTED_ONLY',
  livePayment: 'NOT_VERIFIED',
  officialWalletDriver: 'UNVERIFIED',
  spendCredit: 'UNVERIFIED',
});

function assertAmount(value, name, { allowZero = true } = {}) {
  if (!Number.isInteger(value) || value < 0 || (!allowZero && value === 0)) {
    throw new TypeError(`${name} must be an integer ${allowZero ? '>= 0' : '> 0'}`);
  }
}

function toPaymentType(driverId) {
  const id = Number(driverId);
  if (Object.prototype.hasOwnProperty.call(DRIVER_ID_TO_PAYMENT_TYPE, id)) {
    return DRIVER_ID_TO_PAYMENT_TYPE[id];
  }
  return PAYMENT_TYPES.OTHER;
}

function toDriverName(driverId) {
  const id = Number(driverId);
  if (Object.prototype.hasOwnProperty.call(DRIVER_ID_TO_NAME, id)) {
    return DRIVER_ID_TO_NAME[id];
  }
  return String(driverId);
}

export function normalizeDriver(driver, placement = 'main', order = 0) {
  const id = Number(driver.id);
  return {
    ...driver,
    id,
    order,
    placement,
    paymentType: toPaymentType(id),
    name: toDriverName(id),
  };
}

export function normalizePaymentDrivers(payload = {}) {
  const root = payload?.drivers ?? payload;
  const groups = ['main', 'more', 'modal'];
  return Object.fromEntries(
    groups.map((placement) => [
      placement,
      (Array.isArray(root?.[placement]) ? root[placement] : []).map((driver, index) =>
        normalizeDriver(driver, placement, index),
      ),
    ]),
  );
}

export function flattenPaymentDrivers(normalized = {}) {
  return ['main', 'more', 'modal'].flatMap((placement) => normalized?.[placement] ?? []);
}

export function findDriverById(payload, driverId) {
  const normalized = normalizePaymentDrivers(payload);
  return flattenPaymentDrivers(normalized).find((driver) => Number(driver.id) === Number(driverId));
}

export function applyPaymentDriverFallback(payload, { isPaymentMethodsError = false } = {}) {
  const normalized = normalizePaymentDrivers(payload);
  if (isPaymentMethodsError && normalized.main.length === 0) {
    // Mirrors the source fallback driver (GATEWAY id=1, CASH paymentType).
    normalized.main = [
      normalizeDriver(
        {
          id: DRIVER_IDS.GATEWAY,
          title: 'Online payment (fallback)',
          description: 'Fallback shown by frontend when payment-method discovery fails',
          isActive: true,
          icon: '',
        },
        'main',
        0,
      ),
    ];
  }
  return normalized;
}

export function selectPaymentAmount({
  cart = {},
  credit = {},
  paymentType,
  goldSellRial = 0,
  vendorBalance = 0,
  barghmanBalance = 0,
  barghmanBalanceInstallment = 0,
  hasUserBarghmanMethod = false,
  activeProviderOption = undefined,
} = {}) {
  const payable = Number(cart.payableAmount ?? 0);
  const amounts = {
    [PAYMENT_TYPES.GOLD]: Math.min(payable, goldSellRial || 0),
    [PAYMENT_TYPES.VENDOR_BALANCE]: Math.min(payable, vendorBalance || 0),
    [PAYMENT_TYPES.SALAMPAY]: activeProviderOption?.creditUsage?.utilizedCreditAmount || 0,
    [PAYMENT_TYPES.BARGHMAN_INSTALLMENT]: Math.min(payable, barghmanBalanceInstallment || 0),
    [PAYMENT_TYPES.WALLET]: hasUserBarghmanMethod
      ? Math.min(payable, barghmanBalance || 0)
      : Math.min(payable, credit?.total || 0),
  };
  return Object.prototype.hasOwnProperty.call(amounts, paymentType) ? amounts[paymentType] : 0;
}

export function buildInternalPaymentBody({
  cart = {},
  amount = 0,
  serviceFee = undefined,
  paymentType,
  otherMethodOptions = undefined,
  activeProviderOption = undefined,
  callback = undefined,
} = {}) {
  if (!paymentType) throw new TypeError('paymentType is required');
  const body = { payDrivers: {}, invoiceId: cart.id };
  if (serviceFee && serviceFee.applied) {
    // Source includes the whole serviceFee object under snake_case service_fee.
    body.service_fee = serviceFee;
  }
  const payable = cart.payableAmount;

  switch (paymentType) {
    case PAYMENT_TYPES.SALAMPAY:
      body.optionCode = activeProviderOption?.code;
      body.payDrivers.payLines = { amount: payable, optionCode: activeProviderOption?.code };
      break;
    case PAYMENT_TYPES.OTHER:
      body.payDrivers.onlinePayment = { amount: payable, optionCode: String(otherMethodOptions?.id) };
      body.optionCode = otherMethodOptions?.name;
      break;
    case PAYMENT_TYPES.AZKI:
    case PAYMENT_TYPES.TARA:
    case PAYMENT_TYPES.DIGIPAY:
    case PAYMENT_TYPES.TOROBPAY:
    case PAYMENT_TYPES.KALABARG:
      body.payDrivers[paymentType] = { amount: payable, optionCode: paymentType };
      body.optionCode = paymentType;
      break;
    case PAYMENT_TYPES.VENDOR_BALANCE:
      if (amount) body.payDrivers[paymentType] = { amount };
      if (payable - amount) body.payDrivers.onlinePayment = { amount: payable - amount };
      break;
    default:
      if (paymentType.includes(PAYMENT_TYPES.OTHER)) {
        body.payDrivers.onlinePayment = { amount: payable, optionCode: String(otherMethodOptions?.id) };
        body.optionCode = otherMethodOptions?.name;
      } else if (payable - amount || paymentType === PAYMENT_TYPES.CASH) {
        body.payDrivers.onlinePayment = { amount: payable - amount };
      }
      break;
  }

  if (
    paymentType === PAYMENT_TYPES.WALLET ||
    paymentType === PAYMENT_TYPES.GOLD ||
    paymentType === PAYMENT_TYPES.BARGHMAN_INSTALLMENT
  ) {
    body.payDrivers.wallet = { amount };
  }

  if (callback !== undefined) body.callback = callback;
  return body;
}

export function buildPaymentResultCallback({
  baseOrigin = 'https://basalam.com',
  scope = 'cart',
  surface = 'web',
  userId = undefined,
  vendorOwnerHashId = undefined,
} = {}) {
  let pathname = scope === 'factor' ? '/account/chats/factor/payment/result' : '/cart/payment/result';
  if (surface === 'ios') pathname += '/ios';
  if (surface === 'app') pathname += '/app';
  const params = new URLSearchParams();
  if (userId !== undefined && userId !== null) params.set('userId', String(userId));
  if (scope === 'factor' && vendorOwnerHashId) params.set('identifier', String(vendorOwnerHashId));
  const query = params.toString();
  return `${baseOrigin}${pathname}${query ? `?${query}` : ''}`;
}

export async function discoverPaymentDrivers(client, invoiceId, { utm = undefined } = {}) {
  if (!Number.isInteger(invoiceId) || invoiceId < 1) throw new TypeError('invoiceId must be a positive integer');
  const query = utm ? { utm } : {};
  const response = await client.requestOperation('invoice.paymentDrivers', {
    pathParams: { id: invoiceId },
    query,
  });
  const normalized = normalizePaymentDrivers(response.body);
  return { response, raw: response.body, normalized, flat: flattenPaymentDrivers(normalized) };
}

export async function payInternalInvoice(client, { invoiceId, body }) {
  if (!Number.isInteger(invoiceId) || invoiceId < 1) throw new TypeError('invoiceId must be a positive integer');
  if (body === null || typeof body !== 'object' || Array.isArray(body)) {
    throw new TypeError('payment body must be an object');
  }
  // Mirrors module 42530 CQ: destructure invoiceId out before POSTing.
  const { invoiceId: _bodyInvoiceId, ...payloadWithoutInvoiceId } = body;
  const response = await client.requestOperation('invoice.payment', {
    pathParams: { id: invoiceId },
    body: payloadWithoutInvoiceId,
  });
  return { response, url: response.body?.url ?? null, sentBody: payloadWithoutInvoiceId };
}

export async function payInternalFactor(client, { factorId, body }) {
  if (!Number.isInteger(factorId) || factorId < 1) throw new TypeError('factorId must be a positive integer');
  if (body === null || typeof body !== 'object' || Array.isArray(body)) {
    throw new TypeError('payment body must be an object');
  }
  // Mirrors module 42530 vn: body is sent as-is (factor wrapper does not strip invoiceId).
  const response = await client.requestOperation('factor.pay', {
    pathParams: { factorId },
    body,
  });
  return { response, url: response.body?.url ?? null, sentBody: body };
}

export function buildOfficialPaymentRequest({
  payDrivers,
  callback,
  optionCode = undefined,
  nationalId = undefined,
  payForProSubscription = undefined,
} = {}) {
  if (payDrivers === null || typeof payDrivers !== 'object' || Array.isArray(payDrivers)) {
    throw new TypeError('payDrivers must be an object keyed by driver name');
  }
  const normalizedDrivers = {};
  for (const [key, driver] of Object.entries(payDrivers)) {
    if (driver === null || typeof driver !== 'object' || Array.isArray(driver)) {
      throw new TypeError(`payDrivers[${key}] must be an object`);
    }
    assertAmount(driver.amount, `payDrivers[${key}].amount`);
    const normalized = { amount: driver.amount };
    if (driver.option_code !== undefined) {
      if (
        typeof driver.option_code !== 'string' ||
        driver.option_code.length < 2 ||
        driver.option_code.length > 50
      ) {
        throw new TypeError(`payDrivers[${key}].option_code must be a string of length 2..50`);
      }
      normalized.option_code = driver.option_code;
    }
    normalizedDrivers[key] = normalized;
  }
  if (typeof callback !== 'string' || !callback) throw new TypeError('callback must be a non-empty string');
  const body = { pay_drivers: normalizedDrivers, callback };
  if (optionCode !== undefined) {
    if (typeof optionCode !== 'string' || optionCode.length < 2 || optionCode.length > 50) {
      throw new TypeError('option_code must be a string of length 2..50');
    }
    body.option_code = optionCode;
  }
  if (nationalId !== undefined) body.national_id = String(nationalId);
  if (payForProSubscription !== undefined) body.pay_for_pro_subscription = Boolean(payForProSubscription);
  return body;
}

export const OFFICIAL_PAYMENT_CONTRACT = Object.freeze({
  endpoint: 'POST /v1/invoices/{invoice_id}/payments',
  requestRequired: ['pay_drivers', 'callback'],
  payDriversShape: 'map<string, { amount: integer >= 0, option_code?: string[2..50] }>',
  optionalTopLevel: ['option_code', 'national_id', 'pay_for_pro_subscription'],
  response200Schema: '{} (empty schema; body shape not documented)',
  walletDriverKey: 'UNVERIFIED - public schema does not enumerate driver keys',
  internalVsOfficial:
    'Internal frontend uses camelCase keys (payDrivers, optionCode, onlinePayment, payLines) and top-level invoiceId/service_fee; official schema uses pay_drivers, option_code, callback and does not declare wallet/service_fee fields.',
});

export async function payOfficialInvoice(client, { invoiceId, body }) {
  if (!Number.isInteger(invoiceId) || invoiceId < 1) throw new TypeError('invoiceId must be a positive integer');
  const response = await client.requestOperation('official.invoicePayment', {
    pathParams: { invoice_id: invoiceId },
    body,
  });
  return { response, result: response.body };
}

export function buildOfficialBalanceRequest({ filters } = {}) {
  if (!Array.isArray(filters)) throw new TypeError('filters must be an array of BalanceFilter objects');
  const allowed = new Set(['cash', 'settleable', 'vendor', 'customer', 'gold', 'salam_tamin']);
  const normalizedFilters = filters.map((filter, index) => {
    if (filter === null || typeof filter !== 'object' || Array.isArray(filter)) {
      throw new TypeError(`filters[${index}] must be an object`);
    }
    const normalized = {};
    for (const [key, value] of Object.entries(filter)) {
      if (!allowed.has(key)) throw new TypeError(`Unknown balance filter field: ${key}`);
      if (typeof value !== 'boolean') throw new TypeError(`filters[${index}].${key} must be boolean`);
      normalized[key] = value;
    }
    return normalized;
  });
  return { filters: normalizedFilters };
}

export async function readOfficialWalletBalance(client, { userId, filters }) {
  if (!Number.isInteger(userId) || userId < 1) throw new TypeError('userId must be a positive integer');
  const body = buildOfficialBalanceRequest({ filters });
  // HTTP POST: mock-only in this lab. live-read-only hard-blocks every POST.
  const response = await client.requestOperation('official.walletBalance', {
    pathParams: { user_id: userId },
    body,
  });
  return { response, balances: response.body, requestBody: body };
}

export function buildOfficialSpendCreditRequest({
  reason_id = undefined,
  reference_id,
  amount,
  description,
  types = undefined,
  settleable = undefined,
  references = undefined,
  first_spent_from_cash = undefined,
} = {}) {
  if (reason_id !== undefined && reason_id !== null && !Number.isInteger(reason_id)) {
    throw new TypeError('reason_id must be an integer or null');
  }
  if (!Number.isInteger(reference_id) || reference_id <= 0) {
    throw new TypeError('reference_id must be an integer > 0');
  }
  if (!Number.isInteger(amount) || amount <= 0) throw new TypeError('amount must be an integer > 0');
  if (typeof description !== 'string') throw new TypeError('description must be a string');
  const body = {
    reference_id,
    amount,
    description,
  };
  if (reason_id !== undefined) body.reason_id = reason_id;
  if (types !== undefined) {
    if (types !== null && (!Array.isArray(types) || !types.every(Number.isInteger))) {
      throw new TypeError('types must be an integer array or null');
    }
    body.types = types;
  }
  if (settleable !== undefined) {
    if (settleable !== null && typeof settleable !== 'boolean') {
      throw new TypeError('settleable must be a boolean or null');
    }
    body.settleable = settleable;
  }
  if (references !== undefined) {
    if (
      references !== null &&
      (typeof references !== 'object' ||
        Array.isArray(references) ||
        !Object.values(references).every(Number.isInteger))
    ) {
      throw new TypeError('references must be an object with integer values or null');
    }
    body.references = references;
  }
  if (first_spent_from_cash !== undefined) {
    if (first_spent_from_cash !== null && typeof first_spent_from_cash !== 'boolean') {
      throw new TypeError('first_spent_from_cash must be a boolean or null');
    }
    body.first_spent_from_cash = first_spent_from_cash;
  }
  return body;
}

export async function spendCreditMockOnly(client, { userId, request }) {
  if (!Number.isInteger(userId) || userId < 1) throw new TypeError('userId must be a positive integer');
  const body = buildOfficialSpendCreditRequest(request);
  // HTTP POST: mock-only. Live mode rejects before any network request.
  const response = await client.requestOperation('official.spendCredit', {
    pathParams: { user_id: userId },
    body,
  });
  return { response, result: response.body, requestBody: body };
}

// Exact field names/shape come from official OpenAPI + SDK models/examples.
// No marketplace reason IDs, credit-type enums, or reference-key meanings are
// asserted here; those are explicitly UNVERIFIED.
export const SPEND_CREDIT_DOCUMENTED_FACTS = Object.freeze({
  endpoint: 'POST /v1/users/{user_id}/expenses',
  openApiBodySchema: 'wallet_402c5a_Body_spend_credit_v2_user__user_id__spend_post',
  openApiPathNote:
    'OpenAPI path is /v1/users/{user_id}/expenses while the body schema title references spend_credit_v2_user__user_id__spend_post; SDK create_expense posts to /expenses.',
  required: ['reference_id (int > 0)', 'amount (int > 0)', 'description (string)'],
  optional: [
    'reason_id (int | null): consumption reason ID that must already be defined by the client',
    'types (int[] | null): no public enum/meaning documented',
    'settleable (bool | null): no public semantic definition beyond balance filter field name',
    'references (object<string,int> | null): no public key registry documented',
    'first_spent_from_cash (bool | null, default false): present in OpenAPI schema, not in older SDK model example',
  ],
  referenceExampleFromSdk:
    'SDK example uses references {"order_id": 456, "payment_method": 1} and reason_id=1 only as illustrative values; the docs do not define marketplace reason IDs or allowed reference keys/enums.',
  access:
    'Docs: requires customer.wallet.write permission; local OpenAPI marks HTTPBearer. Wallet SDK docs show ClientCredentials configuration.',
  safety:
    'No real account call was made. No marketplace reason_id, types enum, or references.payment_method mapping is invented or confirmed.',
});

export const SPEND_CREDIT_MOCK_EXAMPLE = Object.freeze({
  note: 'ILLUSTRATIVE SDK-doc example values used only for mock schema testing; reason_id=1 is NOT claimed to be a marketplace reason.',
  userId: 123,
  request: {
    reason_id: 1,
    reference_id: 456,
    amount: 10000,
    description: 'Payment for order #456',
    types: [1, 2],
    settleable: true,
    references: {
      order_id: 456,
      payment_method: 1,
    },
    first_spent_from_cash: false,
  },
});
