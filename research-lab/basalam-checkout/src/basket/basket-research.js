// Track A: basket endpoint research helpers.
// All functions operate through the isolated HTTP client. They are safe to call
// in mock mode; the live-read-only guard in http-client rejects their mutations.

export const BASKET_CLASSIFICATION = Object.freeze({
  endpointContract: 'VERIFIED_WITH_MOCK',
  productionLiveBehavior: 'NOT_VERIFIED',
  notes: 'Source-observed in module 42530 (bundle 86432) and exercised only against the local mock server.',
});

function assertInteger(value, name, { nullable = false, min = undefined } = {}) {
  if (nullable && (value === null || value === undefined)) return;
  if (!Number.isInteger(value)) throw new TypeError(`${name} must be an integer${nullable ? ' or null' : ''}`);
  if (min !== undefined && value < min) throw new TypeError(`${name} must be >= ${min}`);
}

export function summarizeBasket(basket = {}) {
  return {
    id: basket.id ?? null,
    itemCount: basket.itemCount ?? basket.item_count ?? null,
    payableAmount: basket.payableAmount ?? null,
    deliveryMethod: basket.deliveryMethod ?? basket.delivery_method ?? null,
    optionCode: basket.optionCode ?? basket.option_code ?? null,
    totalGrand: basket.costs?.total?.grand ?? null,
    credit: basket.credit ?? null,
    serviceFee: basket.serviceFee ?? null,
    errors: basket.errors ?? [],
    itemIds: Array.isArray(basket.items) ? basket.items.map((item) => item.id) : [],
    items: Array.isArray(basket.items)
      ? basket.items.map((item) => ({
          id: item.id ?? null,
          productId: item.productId ?? item.product_id ?? null,
          variationId: item.variationId ?? item.variation_id ?? null,
          quantity: item.quantity ?? null,
          isAvailable: item.isAvailable ?? null,
          stock: item.stock ?? null,
        }))
      : [],
  };
}

export function buildAddBasketItemRequest({ productId, quantity = 1, variationId = null, isLight = false } = {}) {
  assertInteger(productId, 'productId', { min: 1 });
  assertInteger(quantity, 'quantity', { min: 1 });
  assertInteger(variationId, 'variationId', { nullable: true, min: 1 });
  return {
    query: { light: String(Boolean(isLight)) },
    body: {
      productId,
      quantity: quantity === undefined ? 1 : quantity,
      variationId: variationId === undefined ? null : variationId,
    },
  };
}

export function buildBatchAddBasketItemsRequest({ items = [], type = 'default', isLight = true } = {}) {
  if (!Array.isArray(items)) throw new TypeError('items must be an array');
  return {
    query: { light: String(isLight === undefined ? true : Boolean(isLight)) },
    body: { items, type: type === undefined ? 'default' : type },
  };
}

export async function readBasket(client, params = {}) {
  const response = await client.requestOperation('basket.read', { query: params });
  return { response, basket: response.body, summary: summarizeBasket(response.body) };
}

export async function readBasketSummary(client) {
  const response = await client.requestOperation('basket.summary');
  return { response, body: response.body };
}

export async function addBasketItem(client, input) {
  const { query, body } = buildAddBasketItemRequest(input);
  const response = await client.requestOperation('basket.add', { query, body });
  return { response, result: response.body, requestBody: body };
}

export async function addBasketItemsBatch(client, input) {
  const { query, body } = buildBatchAddBasketItemsRequest(input);
  const response = await client.requestOperation('basket.addBatch', { query, body });
  return { response, result: response.body, requestBody: body };
}

export async function deleteBasketItem(client, id) {
  assertInteger(id, 'basket item id', { min: 1 });
  const response = await client.requestOperation('basket.itemDelete', { pathParams: { id } });
  return { response, result: response.body };
}

export async function readShippingRates(client) {
  const response = await client.requestOperation('basket.shippingRatesRead');
  return { response, rates: response.body };
}

export async function selectShippingRates(client, selection) {
  if (selection === null || typeof selection !== 'object' || Array.isArray(selection)) {
    throw new TypeError('shipping-rate selection must be an object');
  }
  const response = await client.requestOperation('basket.shippingRatesSelect', { body: selection });
  return { response, result: response.body, requestBody: selection };
}

export async function readAddresses(client) {
  const response = await client.requestOperation('basket.addressRead');
  return { response, addresses: response.body };
}

export async function selectBasketAddress(client, addressId) {
  assertInteger(addressId, 'addressId', { min: 1 });
  const response = await client.requestOperation('basket.addressSelect', { body: { addressId } });
  return { response, result: response.body, requestBody: { addressId } };
}

export async function selectDeliveryMethod(client, deliveryMethod) {
  if (typeof deliveryMethod !== 'string' || !deliveryMethod) {
    throw new TypeError('deliveryMethod must be a non-empty string');
  }
  const response = await client.requestOperation('basket.deliveryMethodSelect', { body: { deliveryMethod } });
  return { response, result: response.body, requestBody: { deliveryMethod } };
}

export function compareInternalAndOfficialBasket(internalBasket = {}, officialBasket = {}) {
  const internal = summarizeBasket(internalBasket);
  const official = summarizeBasket(officialBasket);
  return {
    internalId: internal.id,
    officialId: official.id,
    sameId: internal.id === official.id,
    internalItemCount: internal.itemCount,
    officialItemCount: official.itemCount,
    internalTotalGrand: internal.totalGrand,
    officialTotalGrand: official.totalGrand,
    sameTotalGrand: internal.totalGrand === official.totalGrand,
    internalHasPayableAmount: internal.payableAmount !== null,
    officialHasPayableAmount: official.payableAmount !== null,
    casingDifference: {
      internalKeysObserved: ['itemCount', 'deliveryMethod', 'payableAmount', 'optionCode', 'serviceFee'],
      officialSdkKeysObserved: ['item_count', 'delivery_method', 'option_code', 'costs', 'address'],
      note: 'Internal axios response interceptor camelizes keys; official SDK exposes snake_case models.',
    },
    differences: [
      internal.payableAmount !== null && official.payableAmount === null
        ? 'Internal basket exposes payableAmount directly; official BasketResponse model does not declare it.'
        : null,
      internal.itemCount !== null && official.itemCount !== null
        ? 'Both expose an item count (internal itemCount, official item_count) but the summary field names differ.'
        : null,
    ].filter(Boolean),
  };
}

export const BASKET_SERVER_BEHAVIOR_NOTES = Object.freeze({
  duplicateItems:
    'Source wrappers do not document whether the server merges duplicate product/variation rows. The local mock appends; production behavior is UNVERIFIED.',
  variations:
    'Add-item body carries variationId (default null). Frontend varies/warns based on product variation UI, but server selection rules are UNVERIFIED.',
  inventory:
    'Frontend UI checks stock / canAddToCart before showing add action (SOURCE OBSERVATION). Server-side stock rejection response is UNVERIFIED.',
  unavailable:
    'Inactive items have a separate source-observed host/path set on order-stage-1.basalam.com (/basket/inactive-items). Exact activation response/behavior is UNVERIFIED.',
  quantity:
    'Source wrapper defaults quantity to 1 and forwards it; allowed max/step and server clamping are UNVERIFIED.',
  authSession:
    'Basket item id comes from basket response items[].id; account/session identity is implicit in the authenticated request, not in the add-item body.',
});
