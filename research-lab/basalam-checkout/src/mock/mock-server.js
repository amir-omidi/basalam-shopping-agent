import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';

const FIXTURES_DIR = new URL('../../fixtures/', import.meta.url);

function loadJson(name) {
  return JSON.parse(fs.readFileSync(new URL(name, FIXTURES_DIR), 'utf8'));
}

const FIXTURES = {
  basket: loadJson('internal-basket.json'),
  invoice: loadJson('internal-invoice.json'),
  factor: loadJson('internal-factor.json'),
  drivers: loadJson('internal-payment-drivers.json'),
  shippingRates: loadJson('internal-shipping-rates.json'),
  officialBasket: loadJson('official-basket.json'),
  officialPayable: loadJson('official-payable-invoices.json'),
  officialUnpaid: loadJson('official-unpaid-invoices.json'),
  officialOrders: loadJson('official-customer-orders.json'),
  officialOrderDetail: loadJson('official-customer-order-detail.json'),
  officialBalance: loadJson('official-wallet-balance.json'),
  officialSpend: loadJson('official-wallet-spend.json'),
};

function sendJson(res, status, payload) {
  const body = JSON.stringify(payload);
  res.writeHead(status, {
    'Content-Type': 'application/json; charset=utf-8',
    'Content-Length': Buffer.byteLength(body),
    'X-Mock-Server': 'research-lab',
  });
  res.end(body);
}

function readRequestBody(req) {
  return new Promise((resolve, reject) => {
    const chunks = [];
    req.on('data', (chunk) => chunks.push(chunk));
    req.on('end', () => {
      const text = Buffer.concat(chunks).toString('utf8');
      if (!text) return resolve(undefined);
      try {
        resolve(JSON.parse(text));
      } catch (error) {
        reject(error);
      }
    });
    req.on('error', reject);
  });
}

function isPlainObject(value) {
  return value !== null && typeof value === 'object' && !Array.isArray(value);
}

export async function startMockServer() {
  const state = {
    requests: [],
    basket: structuredClone(FIXTURES.basket),
    nextItemId: 502,
    shippingRates: structuredClone(FIXTURES.shippingRates),
    paymentCalls: [],
    flakyHits: 0,
  };

  const server = http.createServer(async (req, res) => {
    const url = new URL(req.url, 'http://127.0.0.1');
    let body;
    try {
      body = await readRequestBody(req);
    } catch {
      sendJson(res, 400, { error: 'invalid_json' });
      return;
    }

    state.requests.push({
      method: req.method,
      pathname: url.pathname,
      query: Object.fromEntries(url.searchParams.entries()),
      headers: req.headers,
      body,
    });

    if (req.method === 'GET' && url.pathname === '/redirect') {
      res.writeHead(302, { Location: '/web/v1/order/basket' });
      res.end();
      return;
    }
    if (req.method === 'GET' && url.pathname === '/flaky') {
      state.flakyHits += 1;
      sendJson(res, 500, { error: 'mock_failure', hits: state.flakyHits });
      return;
    }

    try {
      // ---- Internal /web/v1/order/* (source-observed wrappers) ----
      if (req.method === 'GET' && url.pathname === '/web/v1/order/basket') {
        sendJson(res, 200, state.basket);
        return;
      }
      if (req.method === 'GET' && url.pathname === '/web/v1/order/basket/summary') {
        sendJson(res, 200, {
          id: state.basket.id,
          itemCount: state.basket.items.length,
          payableAmount: state.basket.payableAmount,
          totalGrand: state.basket.costs.total.grand,
        });
        return;
      }

      if (req.method === 'POST' && url.pathname === '/web/v1/order/basket/item') {
        if (!isPlainObject(body) || !Number.isInteger(body.productId)) {
          sendJson(res, 422, { error: 'productId is required' });
          return;
        }
        const quantity = body.quantity === undefined ? 1 : body.quantity;
        const variationId = body.variationId === undefined ? null : body.variationId;
        if (!Number.isInteger(quantity) || quantity <= 0) {
          sendJson(res, 422, { error: 'quantity must be a positive integer' });
          return;
        }
        if (variationId !== null && !Number.isInteger(variationId)) {
          sendJson(res, 422, { error: 'variationId must be null or integer' });
          return;
        }
        const added = {
          id: state.nextItemId++,
          productId: body.productId,
          variationId,
          quantity,
          title: 'Mock added product',
          price: 100000,
          totalPrice: 100000 * quantity,
          isAvailable: true,
          stock: 5,
        };
        state.basket.items.push(added);
        state.basket.itemCount = state.basket.items.length;
        sendJson(res, 200, added);
        return;
      }

      if (req.method === 'POST' && url.pathname === '/web/v1/order/basket/items') {
        if (
          !isPlainObject(body) ||
          !Array.isArray(body.items) ||
          typeof body.type !== 'string' ||
          body.items.length === 0
        ) {
          sendJson(res, 422, { error: 'items array and type string are required' });
          return;
        }
        const addedItems = body.items.map((item) => {
          const quantity = item?.quantity === undefined ? 1 : item.quantity;
          const added = {
            id: state.nextItemId++,
            productId: item?.productId ?? item?.product_id ?? null,
            variationId: item?.variationId ?? item?.variation_id ?? null,
            quantity,
            title: 'Mock batch-added product',
            price: 100000,
            totalPrice: 100000 * (Number.isInteger(quantity) ? quantity : 0),
            isAvailable: true,
            stock: 5,
          };
          state.basket.items.push(added);
          return added;
        });
        state.basket.itemCount = state.basket.items.length;
        sendJson(res, 200, { items: addedItems, type: body.type });
        return;
      }

      const deleteItemMatch = url.pathname.match(/^\/web\/v1\/order\/basket\/item\/(\d+)$/);
      if (req.method === 'DELETE' && deleteItemMatch) {
        const id = Number(deleteItemMatch[1]);
        const before = state.basket.items.length;
        state.basket.items = state.basket.items.filter((item) => item.id !== id);
        state.basket.itemCount = state.basket.items.length;
        sendJson(res, 200, { id, deleted: state.basket.items.length < before });
        return;
      }

      if (req.method === 'GET' && url.pathname === '/web/v1/order/basket/shipping-rates') {
        sendJson(res, 200, state.shippingRates);
        return;
      }
      if (req.method === 'PUT' && url.pathname === '/web/v1/order/basket/shipping-rates') {
        if (!isPlainObject(body)) {
          sendJson(res, 422, { error: 'shipping selection body required' });
          return;
        }
        sendJson(res, 200, { accepted: true, selection: body });
        return;
      }
      if (req.method === 'GET' && url.pathname === '/web/v1/order/address') {
        sendJson(res, 200, { data: [state.basket.address] });
        return;
      }
      if (req.method === 'PUT' && url.pathname === '/web/v1/order/basket/address') {
        if (!isPlainObject(body) || !Number.isInteger(body.addressId)) {
          sendJson(res, 422, { error: 'addressId is required' });
          return;
        }
        state.basket.address.id = body.addressId;
        sendJson(res, 200, { accepted: true, addressId: body.addressId });
        return;
      }
      if (req.method === 'PUT' && url.pathname === '/web/v1/order/basket/delivery-method') {
        if (!isPlainObject(body) || typeof body.deliveryMethod !== 'string') {
          sendJson(res, 422, { error: 'deliveryMethod is required' });
          return;
        }
        state.basket.deliveryMethod = body.deliveryMethod;
        sendJson(res, 200, { accepted: true, deliveryMethod: body.deliveryMethod });
        return;
      }

      if (req.method === 'POST' && url.pathname === '/web/v1/order/factors') {
        if (!isPlainObject(body) || !Number.isInteger(body.userId) || !Number.isInteger(body.vendorId)) {
          sendJson(res, 422, { error: 'userId and vendorId are required' });
          return;
        }
        sendJson(res, 200, { id: FIXTURES.factor.id, userId: body.userId, vendorId: body.vendorId });
        return;
      }
      if (req.method === 'POST' && url.pathname === '/web/v1/order/factors/items') {
        const validItems =
          isPlainObject(body) &&
          Number.isInteger(body.factorId) &&
          body.type === 'default' &&
          Array.isArray(body.items) &&
          body.items.length > 0 &&
          body.items.every(
            (item) =>
              isPlainObject(item) &&
              Number.isInteger(item.quantity) &&
              item.quantity > 0 &&
              Number.isInteger(item.product_id) &&
              (item.variation_id === null || Number.isInteger(item.variation_id)),
          );
        if (!validItems) {
          sendJson(res, 422, {
            error: 'factorId, type="default", and items[{quantity, product_id, variation_id}] are required',
          });
          return;
        }
        sendJson(res, 200, FIXTURES.factor);
        return;
      }
      const factorDetailMatch = url.pathname.match(/^\/web\/v1\/order\/factors\/(\d+)$/);
      if (req.method === 'GET' && factorDetailMatch) {
        sendJson(res, 200, FIXTURES.factor);
        return;
      }
      const factorDeleteMatch = url.pathname.match(/^\/web\/v1\/order\/factors\/(\d+)$/);
      if (req.method === 'DELETE' && factorDeleteMatch) {
        sendJson(res, 200, { id: Number(factorDeleteMatch[1]), deleted: true });
        return;
      }
      const factorPayMatch = url.pathname.match(/^\/web\/v1\/order\/factors\/(\d+)\/payment$/);
      if (req.method === 'POST' && factorPayMatch) {
        if (!isPlainObject(body) || !isPlainObject(body.payDrivers) || !Number.isInteger(body.invoiceId)) {
          sendJson(res, 422, { error: 'factor payment requires invoiceId and payDrivers object' });
          return;
        }
        state.paymentCalls.push({ scope: 'factor', factorId: Number(factorPayMatch[1]), body });
        sendJson(res, 200, {
          url: 'https://mock.invalid/account/chats/factor/payment/result?success=true&invoiceId=9002',
        });
        return;
      }

      if (req.method === 'GET' && url.pathname === '/web/v1/order/invoice/payable') {
        sendJson(res, 200, { data: [FIXTURES.invoice], meta: { page: 1, perPage: 20, total: 1 } });
        return;
      }
      if (req.method === 'GET' && url.pathname === '/web/v1/order/invoice/unpaid') {
        sendJson(res, 200, { data: [FIXTURES.invoice], meta: { total: 1 } });
        return;
      }
      const driversMatch = url.pathname.match(/^\/web\/v1\/order\/invoice\/(\d+)\/payment-drivers$/);
      if (req.method === 'GET' && driversMatch) {
        sendJson(res, 200, FIXTURES.drivers);
        return;
      }
      const invoiceDetailMatch = url.pathname.match(/^\/web\/v1\/order\/invoice\/(\d+)$/);
      if (req.method === 'GET' && invoiceDetailMatch) {
        sendJson(res, 200, FIXTURES.invoice);
        return;
      }
      const invoiceDeleteMatch = url.pathname.match(/^\/web\/v1\/order\/invoice\/(\d+)$/);
      if (req.method === 'DELETE' && invoiceDeleteMatch) {
        sendJson(res, 200, { id: Number(invoiceDeleteMatch[1]), deleted: true });
        return;
      }
      const invoicePayMatch = url.pathname.match(/^\/web\/v1\/order\/invoice\/(\d+)\/payment$/);
      if (req.method === 'POST' && invoicePayMatch) {
        // Mirrors the source wrapper CQ, which destructures invoiceId out of
        // the body before POSTing to this endpoint.
        if (!isPlainObject(body) || body.invoiceId !== undefined) {
          sendJson(res, 422, { error: 'invoiceId must not be present in the URL-addressed invoice payment body' });
          return;
        }
        if (!isPlainObject(body.payDrivers) || typeof body.callback !== 'string') {
          sendJson(res, 422, { error: 'payDrivers object and callback string are required' });
          return;
        }
        state.paymentCalls.push({ scope: 'invoice', invoiceId: Number(invoicePayMatch[1]), body });
        sendJson(res, 200, {
          url: 'https://mock.invalid/cart/payment/result?success=true&invoiceId=7002',
        });
        return;
      }

      // ---- Official Gateway compatibility endpoints (mock only; synthetic) ----
      if (req.method === 'GET' && url.pathname === '/v1/baskets') {
        sendJson(res, 200, FIXTURES.officialBasket);
        return;
      }
      if (req.method === 'GET' && url.pathname === '/v1/baskets/products/10001/status') {
        sendJson(res, 200, { product_id: 10001, is_available: true, stock: 5 });
        return;
      }
      if (req.method === 'GET' && url.pathname === '/v1/invoices/payable') {
        sendJson(res, 200, FIXTURES.officialPayable);
        return;
      }
      if (req.method === 'GET' && url.pathname === '/v1/invoices/unpaid') {
        sendJson(res, 200, FIXTURES.officialUnpaid);
        return;
      }
      if (req.method === 'GET' && url.pathname === '/v1/customer-orders') {
        sendJson(res, 200, FIXTURES.officialOrders);
        return;
      }
      const orderDetailMatch = url.pathname.match(/^\/v1\/customer-orders\/(\d+)$/);
      if (req.method === 'GET' && orderDetailMatch) {
        sendJson(res, 200, FIXTURES.officialOrderDetail);
        return;
      }
      if (req.method === 'GET' && url.pathname === '/v1/pay/methods') {
        sendJson(res, 200, { data: [{ id: 2, title: 'Mock wallet method' }] });
        return;
      }
      const officialPayMatch = url.pathname.match(/^\/v1\/invoices\/(\d+)\/payments$/);
      if (req.method === 'POST' && officialPayMatch) {
        const drivers = body?.pay_drivers;
        const driversValid =
          isPlainObject(drivers) &&
          Object.values(drivers).every(
            (driver) =>
              isPlainObject(driver) &&
              Number.isInteger(driver.amount) &&
              driver.amount >= 0 &&
              (driver.option_code === undefined ||
                (typeof driver.option_code === 'string' &&
                  driver.option_code.length >= 2 &&
                  driver.option_code.length <= 50)),
          );
        if (!driversValid || typeof body?.callback !== 'string') {
          sendJson(res, 422, { error: 'pay_drivers and callback are required by the documented schema' });
          return;
        }
        state.paymentCalls.push({ scope: 'official', invoiceId: Number(officialPayMatch[1]), body });
        // OpenAPI 200 schema is {}, so this URL is only a synthetic mock value.
        sendJson(res, 200, { url: 'https://mock.invalid/official/payment/callback?payment_id=999' });
        return;
      }
      const balanceMatch = url.pathname.match(/^\/v1\/users\/(\d+)\/balance$/);
      if (req.method === 'POST' && balanceMatch) {
        if (!isPlainObject(body) || !Array.isArray(body.filters)) {
          sendJson(res, 422, { error: 'filters array is required' });
          return;
        }
        sendJson(res, 200, FIXTURES.officialBalance);
        return;
      }
      const expenseMatch = url.pathname.match(/^\/v1\/users\/(\d+)\/expenses$/);
      if (req.method === 'POST' && expenseMatch) {
        const valid =
          isPlainObject(body) &&
          Number.isInteger(body.reference_id) &&
          body.reference_id > 0 &&
          Number.isInteger(body.amount) &&
          body.amount > 0 &&
          typeof body.description === 'string' &&
          (body.reason_id === undefined || body.reason_id === null || Number.isInteger(body.reason_id)) &&
          (body.settleable === undefined || body.settleable === null || typeof body.settleable === 'boolean') &&
          (body.types === undefined ||
            body.types === null ||
            (Array.isArray(body.types) && body.types.every(Number.isInteger))) &&
          (body.references === undefined ||
            body.references === null ||
            (isPlainObject(body.references) && Object.values(body.references).every(Number.isInteger)));
        if (!valid) {
          sendJson(res, 422, { error: 'mock Spend Credit schema validation failed' });
          return;
        }
        sendJson(res, 200, FIXTURES.officialSpend);
        return;
      }

      sendJson(res, 404, { error: 'mock_route_not_found', method: req.method, path: url.pathname });
    } catch (error) {
      sendJson(res, 500, { error: 'mock_internal_error', message: String(error?.message || error) });
    }
  });

  await new Promise((resolve, reject) => {
    server.once('error', reject);
    server.listen(0, '127.0.0.1', resolve);
  });

  const address = server.address();
  return {
    baseUrl: `http://127.0.0.1:${address.port}`,
    port: address.port,
    state,
    requests: state.requests,
    async close() {
      await new Promise((resolve) => server.close(resolve));
    },
  };
}

export { FIXTURES as MOCK_FIXTURES };
