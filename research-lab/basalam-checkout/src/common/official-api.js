// Read-only helpers for the official OpenAPI Gateway endpoints used for comparison.
// All of these are GETs, so live-read-only would allow them if credentials were
// supplied. They were exercised only against the local mock server.

export async function readOfficialBasket(client, { refresh = false, sourcePage = undefined } = {}) {
  const query = { refresh };
  if (sourcePage !== undefined) query.source_page = sourcePage;
  const response = await client.requestOperation('official.basketRead', { query });
  return { response, basket: response.body };
}

export async function readOfficialPayableInvoices(client, { page = 1, perPage = 20 } = {}) {
  const response = await client.requestOperation('official.invoicePayable', {
    query: { page, per_page: perPage },
  });
  return { response, invoices: response.body };
}

export async function readOfficialUnpaidInvoices(client, params = {}) {
  const response = await client.requestOperation('official.invoiceUnpaid', { query: params });
  return { response, invoices: response.body };
}

export async function readOfficialCustomerOrders(client, params = {}) {
  const response = await client.requestOperation('official.customerOrders', { query: params });
  return { response, orders: response.body };
}

export async function readOfficialCustomerOrder(client, orderId) {
  if (!Number.isInteger(orderId) || orderId < 1) throw new TypeError('orderId must be a positive integer');
  const response = await client.requestOperation('official.customerOrder', {
    pathParams: { order_id: orderId },
  });
  return { response, order: response.body };
}

export async function readOfficialPayMethods(client, { includeDisabled = false } = {}) {
  const response = await client.requestOperation('official.payMethods', {
    query: { include_disabled: includeDisabled },
  });
  return { response, methods: response.body };
}

export function inspectOrderVerificationFields(order = {}) {
  return {
    id: order.id ?? null,
    paidAt: order.paid_at ?? null,
    hasPaidAt: typeof order.paid_at === 'string' && order.paid_at.length > 0,
    amount: order.amount ?? null,
    hasAmount: Number.isInteger(order.amount),
    parcelCount: Array.isArray(order.parcels) ? order.parcels.length : null,
    paidAtFieldCanIndicateFinalized: typeof order.paid_at === 'string' && order.paid_at.length > 0,
  };
}

export const OFFICIAL_ORDER_VERIFICATION_NOTES = Object.freeze({
  listEndpoint: 'GET /v1/customer-orders -> OrdersResponse { data: OrderSummaryResponse[], next_cursor?, previous_cursor? }',
  detailEndpoint: 'GET /v1/customer-orders/{order_id} -> OrderResponse',
  documentedFields: ['amount', 'paid_at', 'created_at', 'customer', 'parcels', 'amount_drivers', 'coupon_discount', 'credit_amount'],
  permissions: 'Docs state customer.order.read scope is required for a customer; admin access for all orders.',
  gap: 'No live authenticated GET was performed. Exact link between an internal invoice/factor id and customer order id is UNVERIFIED.',
});
