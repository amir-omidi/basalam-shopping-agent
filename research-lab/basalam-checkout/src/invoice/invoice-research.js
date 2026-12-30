// Track B: factor / invoice / checkout-flow research helpers.
// These wrappers mirror source-observed endpoints in module 42530. They are
// exercised only against the local mock server in this lab.

export const FACTOR_STATUS = Object.freeze({
  CANCEL: 1,
  PAID: 2,
  PAYMENT_WAITING: 3,
  BANK_WAITING: 4,
  INVALID: 5,
  EXPIRED: 6,
  UNPAID: 7,
});

export const FACTOR_PAYMENT_METHOD = Object.freeze({
  CART_TO_CART: 0,
  GATEWAY: 1,
  WALLET: 2,
});

export const CHECKOUT_CLASSIFICATION = Object.freeze({
  endpointContracts: 'VERIFIED_WITH_MOCK',
  endToEndFactorToPayableInvoice: 'NOT_VERIFIED',
  customerOrderCreation: 'NOT_VERIFIED',
});

function assertPositiveInt(value, name) {
  if (!Number.isInteger(value) || value < 1) throw new TypeError(`${name} must be a positive integer`);
}

export function buildFactorCreateRequest({ userId, vendorId } = {}) {
  assertPositiveInt(userId, 'userId');
  assertPositiveInt(vendorId, 'vendorId');
  return { userId, vendorId };
}

export function buildFactorItemsRequest({ factorId, items, type = 'default' } = {}) {
  assertPositiveInt(factorId, 'factorId');
  if (!Array.isArray(items) || items.length === 0) {
    throw new TypeError('items must be a non-empty array');
  }
  const normalizedItems = items.map((item, index) => {
    if (item === null || typeof item !== 'object' || Array.isArray(item)) {
      throw new TypeError(`items[${index}] must be an object`);
    }
    assertPositiveInt(item.quantity, `items[${index}].quantity`);
    assertPositiveInt(item.product_id, `items[${index}].product_id`);
    const variationId = item.variation_id === undefined ? null : item.variation_id;
    if (variationId !== null && (!Number.isInteger(variationId) || variationId < 1)) {
      throw new TypeError(`items[${index}].variation_id must be null or a positive integer`);
    }
    return {
      quantity: item.quantity,
      product_id: item.product_id,
      variation_id: variationId,
    };
  });
  return {
    factorId,
    type: type === undefined ? 'default' : type,
    items: normalizedItems,
  };
}

export async function createFactor(client, input) {
  const body = buildFactorCreateRequest(input);
  const response = await client.requestOperation('factor.create', { body });
  return { response, result: response.body, factorId: response.body?.id ?? null, requestBody: body };
}

export async function addFactorItems(client, input) {
  const body = buildFactorItemsRequest(input);
  const response = await client.requestOperation('factor.addItems', { body });
  return { response, result: response.body, requestBody: body };
}

export async function getFactor(client, id) {
  assertPositiveInt(id, 'factor id');
  const response = await client.requestOperation('factor.get', { pathParams: { id } });
  return { response, factor: response.body };
}

export async function deleteFactor(client, id) {
  assertPositiveInt(id, 'factor id');
  const response = await client.requestOperation('factor.delete', { pathParams: { id } });
  return { response, result: response.body };
}

export async function createFactorAndAddItems(client, { userId, vendorId, items }) {
  // Mirrors the chat factor creation order: create factor, then add items with
  // the returned id. Mock-only in this lab; live-read-only blocks both POSTs.
  const created = await createFactor(client, { userId, vendorId });
  if (!created.factorId) throw new Error('Factor creation response did not include an id');
  const added = await addFactorItems(client, { factorId: created.factorId, items, type: 'default' });
  return { created, added, factorId: created.factorId };
}

export async function getPayableInvoices(client, { page = 1, perPage = 20 } = {}) {
  const response = await client.requestOperation('invoice.payable', { query: { page, perPage } });
  return { response, invoices: response.body };
}

export async function getUnpaidInvoices(client, params = {}) {
  const response = await client.requestOperation('invoice.unpaid', { query: params });
  return { response, invoices: response.body };
}

export async function getInvoice(client, id) {
  assertPositiveInt(id, 'invoice id');
  const response = await client.requestOperation('invoice.get', { pathParams: { id } });
  return { response, invoice: response.body };
}

export async function deleteInvoice(client, id) {
  assertPositiveInt(id, 'invoice id');
  const response = await client.requestOperation('invoice.delete', { pathParams: { id } });
  return { response, result: response.body };
}

export function extractCheckoutCosts(source = {}) {
  const cart = source.order ?? source;
  const costs = cart.costs ?? {};
  const serviceFee = cart.serviceFee ?? source.serviceFee ?? null;
  return {
    productsBase: costs.products?.base ?? null,
    productsDiscount: costs.products?.discount ?? null,
    productsGrand: costs.products?.grand ?? null,
    deliveryBase: costs.delivery?.base ?? null,
    deliveryDiscount: costs.delivery?.discount ?? null,
    deliveryGrand: costs.delivery?.grand ?? null,
    totalBase: costs.total?.base ?? null,
    totalDiscount: costs.total?.discount ?? null,
    totalCredit: costs.total?.credit ?? null,
    totalGrand: costs.total?.grand ?? null,
    payableAmount: cart.payableAmount ?? null,
    serviceFeeApplied: Boolean(serviceFee?.applied),
    serviceFeeAmount: serviceFee?.amount ?? 0,
    optionCode: cart.optionCode ?? null,
  };
}

export function summarizeFactor(factor = {}) {
  return {
    id: factor.id ?? null,
    userId: factor.userId ?? null,
    vendorId: factor.vendorId ?? null,
    statusCode: factor.status?.code ?? null,
    statusName:
      Object.entries(FACTOR_STATUS).find(([, code]) => code === factor.status?.code)?.[0] ?? 'UNKNOWN',
    orderId: factor.order?.id ?? null,
    totals: extractCheckoutCosts(factor),
    vendorOwnerHashId: factor.order?.vendors?.[0]?.owner?.hashId ?? null,
  };
}

export function summarizeInvoice(invoice = {}) {
  return {
    id: invoice.id ?? null,
    statusCode: invoice.status?.code ?? null,
    statusName:
      Object.entries(FACTOR_STATUS).find(([, code]) => code === invoice.status?.code)?.[0] ?? 'UNKNOWN',
    totals: extractCheckoutCosts(invoice),
    itemIds: Array.isArray(invoice.items) ? invoice.items.map((item) => item.id) : [],
    vendorOwnerHashId: invoice.vendors?.[0]?.owner?.hashId ?? null,
  };
}

export function findStatusName(code) {
  return Object.entries(FACTOR_STATUS).find(([, value]) => value === code)?.[0] ?? 'UNKNOWN';
}

export const CHECKOUT_OBJECT_DISTINCTIONS = Object.freeze({
  factor:
    'Internal vendor/chat object created with POST /web/v1/order/factors {userId, vendorId}; gets items via POST /web/v1/order/factors/items. Bundle 18346 then posts a chat message {messageType:"factor", content:{entityId: factorId}}.',
  invoice:
    'Internal invoice endpoints address an invoice id: GET /invoice/payable, /invoice/unpaid, /invoice/{id}, /invoice/{id}/payment-drivers, POST /invoice/{id}/payment, DELETE /invoice/{id}.',
  payableInvoice:
    'GET /web/v1/order/invoice/payable returns invoice-like records; exact server transition from a basket/factor into this list is NOT observed in the downloaded bundles.',
  customerOrder:
    'Official GET /v1/customer-orders and /v1/customer-orders/{order_id} expose customer orders with amount and paid_at. The exact internal event that creates one is not observed in the downloaded bundles.',
});

export const UNVERIFIED_CHECKOUT_TRANSITIONS = Object.freeze([
  'No downloaded-bundle call was found that converts the active basket (GET /web/v1/order/basket) into a payable invoice id.',
  'No downloaded-bundle call was found that converts a factor created by POST /web/v1/order/factors into a payable invoice id.',
  'Relationships between basket item id, factor id, factor.order.id, invoice id, and customer order id are not proven by source or fixtures.',
  'Creating a factor is NOT proven to create a payable invoice; it is a distinct source-observed endpoint/entity.',
  'Creating/marking an invoice payable and creating a customer order are NOT proven and must not be inferred from the existence of list endpoints.',
]);
