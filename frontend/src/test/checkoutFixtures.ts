import type {
  CheckoutWorkflowOperation,
  CheckoutWorkflowProduct,
  CheckoutWorkflowSession,
  CheckoutWorkflowStage,
  CheckoutWorkflowSummary,
} from '../services/internalCheckoutApi';

export const WORKFLOW_STAGE_IDS = [
  'product_analysis',
  'basket_request',
  'shipping_address',
  'factor_request',
  'payable_invoice',
  'wallet_payment',
  'order_verification',
] as const;

export const FACTOR_INVOICE_NOTICE =
  'مسیرهای Factor و Invoice شناسایی شده‌اند، اما تبدیل قطعی Factor یا سبد خرید به فاکتور قابل پرداخت هنوز تأیید نشده است.';

export const WALLET_SOURCE_SENTENCE =
  'ساختار درخواست پرداخت با کیف پول از کدهای سمت کاربر باسلام استخراج و بازسازی شده است.';

export const FINAL_TITLE = 'بررسی مسیر خرید به پایان رسید';
export const FINAL_MESSAGE =
  'زیرساخت ساخت درخواست‌ها و بررسی مسیر خرید پیاده‌سازی شده است؛ اما تکمیل خرید واقعی همچنان به تأیید چند مرحله از APIهای داخلی باسلام نیاز دارد.';

export function makeProduct(
  overrides: Partial<CheckoutWorkflowProduct> = {},
): CheckoutWorkflowProduct {
  const productId = overrides.productId ?? 101;
  return {
    id: String(productId),
    productId,
    sourceId: String(productId),
    name: 'محصول آزمایشی',
    quantity: 1,
    variationId: null,
    price: 250000,
    priceLabel: '۲۵۰٬۰۰۰ تومان',
    effectivePrice: 250000,
    priceSource: 'product.price',
    sellerName: 'فروشنده آزمایشی',
    description: 'توضیح کوتاه محصول',
    productUrl: `https://basalam.com/product/${productId}/test`,
    imageUrl: null,
    analysisNotes: ['تنوعی برای این محصول تعیین نشده است.'],
    ...overrides,
  };
}

export function makeOperation(
  overrides: Partial<CheckoutWorkflowOperation> = {},
): CheckoutWorkflowOperation {
  const method = overrides.method ?? 'POST';
  const path = overrides.path ?? '/web/v1/order/basket/item';
  const body = overrides.preview?.body ?? {
    productId: 101,
    quantity: 1,
    variationId: null,
  };
  const operationId = overrides.operationId ?? 'internal.basket.add-item';
  const executionMode = overrides.executionMode ?? 'mock';
  const executionStatus = overrides.executionStatus ?? 'MOCK_RESULT';
  const preview = {
    operation: operationId,
    method,
    baseUrl: 'https://services.basalam.com',
    resolvedPath: path,
    url: `https://services.basalam.com${path}`,
    headersDescription: { Authorization: 'Bearer [REDACTED]' },
    query: {},
    body,
    evidence: 'SOURCE OBSERVATION',
    sideEffect: 'STATE_CHANGING',
    executionAllowed: false,
    liveReadOnlyAllowed: false,
    executionReason: 'اجرای واقعی تغییر وضعیت غیرفعال است.',
    payloadSemanticsVerified: false,
    payloadUncertainty: 'شکل دقیق پاسخ زنده UNVERIFIED است.',
    wrapperBehavior: '',
    destination: 'internal-basalam',
    ...overrides.preview,
  };
  return {
    key: 'basket_add_item',
    operationName: 'ساخت درخواست افزودن محصول به سبد',
    operationId,
    method,
    baseUrl: 'https://services.basalam.com',
    path,
    registeredPath: path,
    url: preview.url,
    preview,
    result:
      executionMode === 'mock'
        ? {
            operation: operationId,
            mode: 'mock',
            status: executionStatus,
            evidence: 'MOCK TESTED',
            executed: true,
            synthetic: true,
            httpStatus: 200,
            contentType: 'application/json',
            request: preview,
            parsedResponse: { id: 502, mock: true },
            rawResponse: { id: 502, mock: true },
            unknownFields: [],
            unknownResponseStructure: false,
            limitations: ['اجرای واقعی تغییر وضعیت غیرفعال است.'],
            message: 'MOCK RESULT — پاسخ شبیه‌سازی‌شدهٔ محلی؛ هیچ درخواست شبکه‌ای ارسال نشد.',
          }
        : null,
    executionMode,
    executionStatus,
    executionNote:
      executionMode === 'mock'
        ? 'درخواست در محیط شبیه‌سازی (Mock) آزمایش شد؛ هیچ تغییر واقعی در باسلام انجام نشد.'
        : 'درخواست فقط پیش‌نمایش است؛ اجرای واقعی انجام نشد.',
    evidence: 'SOURCE OBSERVATION',
    builderStatus: 'IMPLEMENTED_MOCK',
    testStatus: executionMode === 'mock' ? 'MOCK TESTED' : 'NOT_EXECUTED',
    sideEffect: 'STATE_CHANGING',
    liveExecutionAllowed: false,
    liveExecutionStatus: 'LIVE_EXECUTION_DISABLED',
    realBasalamExecution: false,
    financialOperation: false,
    limitations: ['اجرای واقعی تغییر وضعیت غیرفعال است.'],
    sourceReference: 'research-lab/basalam-checkout/reports/CHECKOUT_EXPERIMENT_REPORT.md',
    ...overrides,
  };
}

function emptyStage(
  id: string,
  order: number,
  title: string,
  subtitle: string,
): CheckoutWorkflowStage {
  return {
    id,
    order,
    title,
    subtitle,
    status: 'pending',
    eventMessage: '',
    explanation: '',
    operations: [],
    limitations: [],
    unresolvedNotice: null,
    technicalDetails: {},
  };
}

export function makeStages(product: CheckoutWorkflowProduct = makeProduct()): CheckoutWorkflowStage[] {
  const walletNote =
    `${WALLET_SOURCE_SENTENCE} درخواست در محیط شبیه‌سازی (Mock) آزمایش شد؛ پرداخت واقعی انجام نشد و کیف پول واقعی کسر نشد.`;

  return [
    {
      ...emptyStage(
        'product_analysis',
        1,
        'تحلیل محصول انتخاب‌شده',
        'استخراج شناسه‌ها و مقدارهای لازم برای ساخت درخواست‌ها',
      ),
      status: 'completed',
      eventMessage: 'اطلاعات محصول انتخاب‌شده دریافت شد.',
      explanation:
        'محصول انتخاب‌شده برای ساخت درخواست‌های خرید تحلیل شد و مقدارهای عددی لازم برای مراحل بعد آماده شد.',
      technicalDetails: {
        productId: product.productId,
        quantity: product.quantity,
        variationId: product.variationId,
        priceUsedForRequests: product.effectivePrice,
        priceSource: product.priceSource,
      },
    },
    {
      ...emptyStage(
        'basket_request',
        2,
        'آماده‌سازی درخواست سبد خرید',
        'شناسایی endpoint داخلی و ساخت JSON افزودن محصول به سبد',
      ),
      status: 'completed',
      eventMessage: 'درخواست افزودن محصول به سبد خرید ساخته شد.',
      explanation:
        'Endpoint داخلی سبد خرید شناسایی شد. ساختار پارامترهای productId، quantity و variationId توسط builder بک‌اند آماده شد؛ اجرای واقعی تغییر وضعیت سبد خرید غیرفعال است و فقط Mock اجرا شد.',
      operations: [
        makeOperation({
          key: 'basket_add_item',
          operationId: 'internal.basket.add-item',
          method: 'POST',
          path: '/web/v1/order/basket/item',
          preview: {
            operation: 'internal.basket.add-item',
            method: 'POST',
            baseUrl: 'https://services.basalam.com',
            resolvedPath: '/web/v1/order/basket/item',
            url: 'https://services.basalam.com/web/v1/order/basket/item?light=false',
            headersDescription: { Authorization: 'Bearer [REDACTED]' },
            query: { light: 'false' },
            body: {
              productId: product.productId,
              quantity: product.quantity,
              variationId: product.variationId,
            },
            evidence: 'SOURCE OBSERVATION',
            sideEffect: 'STATE_CHANGING',
            executionAllowed: false,
            liveReadOnlyAllowed: false,
            executionReason: 'اجرای واقعی تغییر وضعیت غیرفعال است.',
            payloadSemanticsVerified: false,
            payloadUncertainty:
              'نام فیلدهای بدنه camelCase از منبع مشاهده شده است؛ ادغام تکراری، موجودی و رفتار سرور UNVERIFIED است.',
            wrapperBehavior: 'light به query منتقل می‌شود.',
            destination: 'internal-basalam',
          },
          executionNote:
            'درخواست افزودن محصول به سبد خرید ساخته شد و در محیط شبیه‌سازی (Mock) آزمایش شد؛ سبد واقعی باسلام تغییر نکرد.',
        }),
      ],
      limitations: [
        'هیچ درخواست شبکه‌ای به باسلام ارسال نشد؛ نتیجهٔ Mock به معنی تغییر واقعی سبد خرید نیست.',
      ],
    },
    {
      ...emptyStage(
        'shipping_address',
        3,
        'بررسی ارسال، آدرس و روش تحویل',
        'بررسی ساختار محاسبه هزینه ارسال و انتخاب روش تحویل',
      ),
      status: 'completed',
      eventMessage: 'ساختار محاسبه هزینه ارسال و انتخاب روش تحویل بررسی شد.',
      explanation:
        'Endpointهای نرخ ارسال، آدرس و روش تحویل شناسایی شدند. خواندن نرخ‌های ارسال در Mock آزمایش شد؛ درخواست‌های وابسته به شناسه‌های حساب فقط پیش‌نمایش ساختار هستند.',
      operations: [
        makeOperation({
          key: 'shipping_rates_read',
          operationName: 'خواندن نرخ‌های ارسال',
          operationId: 'internal.shipping.rates.read',
          method: 'GET',
          path: '/web/v1/order/shipping/rates',
          preview: {
            operation: 'internal.shipping.rates.read',
            method: 'GET',
            baseUrl: 'https://services.basalam.com',
            resolvedPath: '/web/v1/order/shipping/rates',
            url: 'https://services.basalam.com/web/v1/order/shipping/rates',
            headersDescription: { Authorization: 'Bearer [REDACTED]' },
            query: {},
            body: null,
            evidence: 'SOURCE OBSERVATION',
            sideEffect: 'READ_ONLY',
            executionAllowed: false,
            liveReadOnlyAllowed: true,
            executionReason: 'درخواست فقط خواندنی؛ Mock مجاز است.',
            payloadSemanticsVerified: false,
            payloadUncertainty: 'شکل پاسخ سرور زنده UNVERIFIED است.',
            wrapperBehavior: '',
            destination: 'shipping_address',
          },
          executionNote:
            'ساختار درخواست محاسبه هزینه ارسال آماده شد و در محیط Mock آزمایش شد؛ اجرای واقعی تغییر وضعیت غیرفعال است.',
        }),
        makeOperation({
          key: 'shipping_rates_select',
          operationName: 'انتخاب نرخ ارسال',
          operationId: 'internal.shipping.rates.select',
          method: 'POST',
          path: '/web/v1/order/shipping/rates/select',
          executionMode: 'preview_only',
          executionStatus: 'PREVIEW_ONLY',
          preview: {
            operation: 'internal.shipping.rates.select',
            method: 'POST',
            baseUrl: 'https://services.basalam.com',
            resolvedPath: '/web/v1/order/shipping/rates/select',
            url: 'https://services.basalam.com/web/v1/order/shipping/rates/select',
            headersDescription: { Authorization: 'Bearer [REDACTED]' },
            query: {},
            body: { rateId: 801, deliveryMethod: 'post' },
            evidence: 'SOURCE OBSERVATION',
            sideEffect: 'STATE_CHANGING',
            executionAllowed: false,
            liveReadOnlyAllowed: false,
            executionReason: 'اجرای واقعی تغییر وضعیت غیرفعال است.',
            payloadSemanticsVerified: false,
            payloadUncertainty:
              'شکل دقیق بدنهٔ انتخاب نرخ ارسال در منبع قطعی نیست و UNVERIFIED محسوب می‌شود.',
            wrapperBehavior: '',
            destination: 'shipping_address',
          },
          result: null,
          executionNote:
            'درخواست آماده است، اما شناسهٔ نرخ ارسال واقعی در اختیار نیست و این بدنهٔ نمونه فقط ساختار را نشان می‌دهد؛ اجرای واقعی غیرفعال است.',
        }),
      ],
      limitations: [
        'شناسه‌های واقعی آدرس و نرخ ارسال در اختیار نیست؛ مقادیر نمونهٔ بک‌اند فقط ساختار درخواست را نمایش می‌دهند.',
      ],
    },
    {
      ...emptyStage(
        'factor_request',
        4,
        'بررسی ساختار Factor',
        'بازسازی مسیر ایجاد Factor و افزودن آیتم‌های سفارش',
      ),
      status: 'completed',
      eventMessage: 'مسیر ایجاد Factor و افزودن آیتم‌های سفارش شناسایی شده است.',
      explanation:
        'Endpointهای ساخت Factor و افزودن اقلام با ساختار snake_case بازسازی شدند. Factor یک موجودیت جداست و ساخت آن به‌طور خودکار به Invoice قابل پرداخت تبدیل نمی‌شود.',
      operations: [
        makeOperation({
          key: 'factor_create',
          operationName: 'ساخت Factor',
          operationId: 'internal.factor.create',
          method: 'POST',
          path: '/web/v1/order/factors',
          executionMode: 'preview_only',
          executionStatus: 'PREVIEW_ONLY',
          preview: {
            operation: 'internal.factor.create',
            method: 'POST',
            baseUrl: 'https://services.basalam.com',
            resolvedPath: '/web/v1/order/factors',
            url: 'https://services.basalam.com/web/v1/order/factors',
            headersDescription: { Authorization: 'Bearer [REDACTED]' },
            query: {},
            body: { userId: 123, vendorId: 3001 },
            evidence: 'SOURCE OBSERVATION',
            sideEffect: 'STATE_CHANGING',
            executionAllowed: false,
            liveReadOnlyAllowed: false,
            executionReason: 'اجرای واقعی تغییر وضعیت غیرفعال است.',
            payloadSemanticsVerified: false,
            payloadUncertainty:
              'ساخت Factor ثابت نمی‌کند که Invoice قابل پرداخت یا سفارش مشتری ساخته شده است.',
            wrapperBehavior: '',
            destination: 'factor',
          },
          result: null,
          executionNote:
            'ساختار درخواست ساخت Factor با شناسه‌های نمونه آماده شد؛ Factor واقعی ایجاد نشد و اجرای واقعی غیرفعال است.',
        }),
        makeOperation({
          key: 'factor_add_items',
          operationName: 'افزودن آیتم‌های Factor',
          operationId: 'internal.factor.add-items',
          method: 'POST',
          path: '/web/v1/order/factors/items',
          executionMode: 'preview_only',
          executionStatus: 'PREVIEW_ONLY',
          preview: {
            operation: 'internal.factor.add-items',
            method: 'POST',
            baseUrl: 'https://services.basalam.com',
            resolvedPath: '/web/v1/order/factors/items',
            url: 'https://services.basalam.com/web/v1/order/factors/items',
            headersDescription: { Authorization: 'Bearer [REDACTED]' },
            query: {},
            body: {
              factorId: 9001,
              type: 'default',
              items: [
                {
                  quantity: product.quantity,
                  product_id: product.productId,
                  variation_id: product.variationId,
                },
              ],
            },
            evidence: 'SOURCE OBSERVATION',
            sideEffect: 'STATE_CHANGING',
            executionAllowed: false,
            liveReadOnlyAllowed: false,
            executionReason: 'اجرای واقعی تغییر وضعیت غیرفعال است.',
            payloadSemanticsVerified: false,
            payloadUncertainty:
              'نام فیلدهای قلم snake_case است و با بدنهٔ سبد متفاوت است؛ تبدیل Factor به Invoice قابل پرداخت و رفتار کامل سرور UNVERIFIED است.',
            wrapperBehavior: '',
            destination: 'factor',
          },
          result: null,
          executionNote:
            'درخواست افزودن آیتم‌های Factor با فیلدهای snake_case و محصول انتخاب‌شده ساخته شد؛ شناسهٔ Factor نمونه است و اجرای واقعی غیرفعال است.',
        }),
      ],
      limitations: [
        'شناسهٔ واقعی کاربر، فروشنده و Factor در اختیار نیست؛ مقادیر نمونه فقط برای ساخت ساختار درخواست استفاده شده‌اند.',
        'Factor واقعی ایجاد نشد و اجرای واقعی تغییر وضعیت غیرفعال است.',
      ],
      unresolvedNotice:
        'Factor یک موجودیت جداست و به‌طور خودکار معادل Invoice قابل پرداخت نیست؛ تبدیل قطعی آن هنوز تأیید نشده است.',
    },
    {
      ...emptyStage(
        'payable_invoice',
        5,
        'بررسی Invoice قابل پرداخت',
        'کشف endpointهای Invoice و driverهای پرداخت',
      ),
      status: 'completed',
      eventMessage: 'مسیرهای Invoice و کشف driverهای پرداخت شناسایی شده‌اند.',
      explanation:
        'Endpointهای خواندن فهرست و جزئیات Invoice، فهرست پرداخت‌نشده‌ها و کشف driverهای پرداخت شناسایی شدند. هیچ endpoint ساخت Invoice از سبد یا Factor در تحقیقات مشاهده نشد.',
      operations: [
        makeOperation({
          key: 'invoice_payable',
          operationName: 'خواندن Invoiceهای قابل پرداخت',
          operationId: 'internal.invoice.payable',
          method: 'GET',
          path: '/web/v1/order/invoice/payable',
          preview: {
            operation: 'internal.invoice.payable',
            method: 'GET',
            baseUrl: 'https://services.basalam.com',
            resolvedPath: '/web/v1/order/invoice/payable',
            url: 'https://services.basalam.com/web/v1/order/invoice/payable?page=1&perPage=20',
            headersDescription: { Authorization: 'Bearer [REDACTED]' },
            query: { page: '1', perPage: '20' },
            body: null,
            evidence: 'SOURCE OBSERVATION',
            sideEffect: 'READ_ONLY',
            executionAllowed: false,
            liveReadOnlyAllowed: true,
            executionReason: 'درخواست فقط خواندنی؛ Mock مجاز است.',
            payloadSemanticsVerified: false,
            payloadUncertainty: 'شکل دقیق پاسخ سرور زنده UNVERIFIED است.',
            wrapperBehavior: '',
            destination: 'invoice',
          },
          executionNote:
            'Endpoint خواندن Invoiceهای قابل پرداخت شناسایی شد و درخواست آن در محیط Mock آزمایش شد؛ این عملیات فقط خواندن است.',
        }),
        makeOperation({
          key: 'invoice_get',
          operationName: 'خواندن جزئیات Invoice',
          operationId: 'internal.invoice.get',
          method: 'GET',
          path: '/web/v1/order/invoice/7002',
          registeredPath: '/web/v1/order/invoice/{id}',
          executionMode: 'preview_only',
          executionStatus: 'PREVIEW_ONLY',
          preview: {
            operation: 'internal.invoice.get',
            method: 'GET',
            baseUrl: 'https://services.basalam.com',
            resolvedPath: '/web/v1/order/invoice/7002',
            url: 'https://services.basalam.com/web/v1/order/invoice/7002',
            headersDescription: { Authorization: 'Bearer [REDACTED]' },
            query: {},
            body: null,
            evidence: 'SOURCE OBSERVATION',
            sideEffect: 'READ_ONLY',
            executionAllowed: false,
            liveReadOnlyAllowed: true,
            executionReason: 'درخواست فقط خواندنی؛ Mock مجاز است.',
            payloadSemanticsVerified: false,
            payloadUncertainty: 'شکل دقیق پاسخ سرور زنده UNVERIFIED است.',
            wrapperBehavior: '',
            destination: 'invoice',
          },
          result: null,
          executionNote:
            'درخواست جزئیات Invoice با شناسهٔ نمونه ساخته شد؛ شناسهٔ Invoice واقعی در اختیار نیست و اجرای واقعی انجام نشد.',
        }),
      ],
      limitations: [
        'هیچ endpoint ساخت Invoice یا گذار قطعی از سبد/Factor به Invoice قابل پرداخت مشاهده نشده است.',
        'شکل دقیق پاسخ سرور برای این endpointها UNVERIFIED است.',
      ],
      unresolvedNotice: FACTOR_INVOICE_NOTICE,
    },
    {
      ...emptyStage(
        'wallet_payment',
        6,
        'آماده‌سازی درخواست پرداخت کیف پول',
        'بازسازی payload پرداخت داخلی و آزمایش Mock آن',
      ),
      status: 'completed',
      eventMessage: 'ساختار درخواست پرداخت کیف پول ساخته و در محیط Mock آزمایش شد.',
      explanation:
        'بدنهٔ پرداخت کیف پول توسط Builder بک‌اند تولید شد. در wrapper پرداخت Invoice داخلی، invoiceId از بدنه حذف و در مسیر endpoint قرار می‌گیرد؛ اجرای واقعی پرداخت با LIVE_EXECUTION_DISABLED مسدود است.',
      operations: [
        makeOperation({
          key: 'invoice_payment_wallet',
          operationName: 'ساخت درخواست پرداخت با کیف پول',
          operationId: 'internal.invoice.payment',
          method: 'POST',
          path: '/web/v1/order/invoice/7002/payment',
          registeredPath: '/web/v1/order/invoice/{id}/payment',
          preview: {
            operation: 'internal.invoice.payment',
            method: 'POST',
            baseUrl: 'https://services.basalam.com',
            resolvedPath: '/web/v1/order/invoice/7002/payment',
            url: 'https://services.basalam.com/web/v1/order/invoice/7002/payment',
            headersDescription: { Authorization: 'Bearer [REDACTED]' },
            query: {},
            body: {
              payDrivers: { wallet: { amount: product.effectivePrice } },
              callback: 'https://basalam.com/cart/payment/result',
            },
            evidence: 'SOURCE OBSERVATION',
            sideEffect: 'STATE_CHANGING',
            executionAllowed: false,
            liveReadOnlyAllowed: false,
            executionReason: 'اجرای واقعی تغییر وضعیت غیرفعال است.',
            payloadSemanticsVerified: false,
            payloadUncertainty:
              'قرارداد پرداخت داخلی و شاخه‌های wallet/onlinePayment/vendor_balance از منبع مشاهده شده‌اند اما مستند رسمی نیستند؛ کسر واقعی کیف پول، تسویه و موفقیت پرداخت UNVERIFIED است.',
            wrapperBehavior:
              'envelope_invoice_payment: builder ابتدا invoiceId را می‌سازد و wrapper منبع (CQ) پیش از POST آن را از بدنه حذف می‌کند.',
            destination: 'browser_redirect_to_response_url (/cart/payment/result)',
          },
          executionNote: walletNote,
          financialOperation: true,
          realPayment: 'NOT_VERIFIED',
          limitations: [
            WALLET_SOURCE_SENTENCE,
            'پرداخت واقعی انجام نشده و کیف پول واقعی کسر نشده است؛ نتیجهٔ Mock به معنی پرداخت موفق نیست.',
          ],
        }),
        makeOperation({
          key: 'invoice_payment_mixed',
          operationName: 'نمونهٔ ترکیبی کیف پول + پرداخت آنلاین',
          operationId: 'internal.invoice.payment',
          method: 'POST',
          path: '/web/v1/order/invoice/7002/payment',
          registeredPath: '/web/v1/order/invoice/{id}/payment',
          executionMode: 'preview_only',
          executionStatus: 'PREVIEW_ONLY',
          preview: {
            operation: 'internal.invoice.payment',
            method: 'POST',
            baseUrl: 'https://services.basalam.com',
            resolvedPath: '/web/v1/order/invoice/7002/payment',
            url: 'https://services.basalam.com/web/v1/order/invoice/7002/payment',
            headersDescription: { Authorization: 'Bearer [REDACTED]' },
            query: {},
            body: {
              payDrivers: {
                wallet: { amount: Math.floor(product.effectivePrice / 2) },
                onlinePayment: {
                  amount: product.effectivePrice - Math.floor(product.effectivePrice / 2),
                },
              },
              callback: 'https://basalam.com/cart/payment/result',
            },
            evidence: 'SOURCE OBSERVATION',
            sideEffect: 'STATE_CHANGING',
            executionAllowed: false,
            liveReadOnlyAllowed: false,
            executionReason: 'اجرای واقعی تغییر وضعیت غیرفعال است.',
            payloadSemanticsVerified: false,
            payloadUncertainty:
              'قرارداد پرداخت داخلی و شاخه‌های wallet/onlinePayment/vendor_balance از منبع مشاهده شده‌اند اما مستند رسمی نیستند؛ کسر واقعی کیف پول، تسویه و موفقیت پرداخت UNVERIFIED است.',
            wrapperBehavior:
              'envelope_invoice_payment: builder ابتدا invoiceId را می‌سازد و wrapper منبع (CQ) پیش از POST آن را از بدنه حذف می‌کند.',
            destination: 'browser_redirect_to_response_url (/cart/payment/result)',
          },
          result: null,
          executionNote:
            'شاخهٔ کیف پول جزئی همراه با onlinePayment با همان builder بک‌اند ساخته شد؛ این کارت فقط پیش‌نمایش است و هیچ پرداختی را اجرا نکرده است.',
          financialOperation: true,
          realPayment: 'NOT_VERIFIED',
          limitations: [WALLET_SOURCE_SENTENCE],
        }),
      ],
      limitations: [
        WALLET_SOURCE_SENTENCE,
        'پرداخت واقعی انجام نشده و کیف پول واقعی کسر نشده است؛ نتیجهٔ Mock به معنی پرداخت موفق نیست.',
      ],
      technicalDetails: {
        syntheticInvoiceId: 7002,
        effectivePayableAmount: product.effectivePrice,
        realPaymentVerified: false,
      },
    },
    {
      ...emptyStage(
        'order_verification',
        7,
        'بررسی امکان تأیید سفارش',
        'کشف endpointهای رسمی بررسی سفارش مشتری',
      ),
      status: 'unverified',
      eventMessage:
        'Endpointهای بررسی سفارش مشتری شناسایی شدند، اما سفارش واقعی برای تأیید وجود ندارد.',
      explanation:
        'این Endpointهای رسمی می‌توانند برای بررسی سفارش‌های نهایی استفاده شوند؛ چون هیچ خرید واقعی کامل نشده است، سفارش واقعی ایجاد یا تأیید نشد.',
      operations: [
        makeOperation({
          key: 'customer_orders_list',
          operationName: 'خواندن فهرست سفارش‌های مشتری',
          operationId: 'official.customer-orders.list',
          method: 'GET',
          path: '/v1/customer-orders',
          executionMode: 'preview_only',
          executionStatus: 'PREVIEW_ONLY',
          preview: {
            operation: 'official.customer-orders.list',
            method: 'GET',
            baseUrl: 'https://openapi.basalam.com',
            resolvedPath: '/v1/customer-orders',
            url: 'https://openapi.basalam.com/v1/customer-orders?per_page=20&sort=paid_at:desc',
            headersDescription: { Authorization: 'Bearer [REDACTED]' },
            query: { per_page: '20', sort: 'paid_at:desc' },
            body: null,
            evidence: 'VERIFIED FACT',
            sideEffect: 'READ_ONLY',
            executionAllowed: false,
            liveReadOnlyAllowed: true,
            executionReason: 'خواندن سفارش رسمی؛ اما سفارش واقعی وجود ندارد.',
            payloadSemanticsVerified: true,
            payloadUncertainty: '',
            wrapperBehavior: '',
            destination: 'official',
          },
          result: null,
          executionNote:
            'Endpoint رسمی بررسی سفارش‌ها شناسایی شد؛ چون خرید واقعی کامل نشده، سفارش واقعی برای تأیید وجود ندارد و فقط پیش‌نمایش ساختار نمایش داده می‌شود.',
        }),
        makeOperation({
          key: 'customer_orders_get',
          operationName: 'خواندن جزئیات سفارش مشتری',
          operationId: 'official.customer-orders.get',
          method: 'GET',
          path: '/v1/customer-orders/8001',
          registeredPath: '/v1/customer-orders/{id}',
          executionMode: 'preview_only',
          executionStatus: 'PREVIEW_ONLY',
          preview: {
            operation: 'official.customer-orders.get',
            method: 'GET',
            baseUrl: 'https://openapi.basalam.com',
            resolvedPath: '/v1/customer-orders/8001',
            url: 'https://openapi.basalam.com/v1/customer-orders/8001',
            headersDescription: { Authorization: 'Bearer [REDACTED]' },
            query: {},
            body: null,
            evidence: 'VERIFIED FACT',
            sideEffect: 'READ_ONLY',
            executionAllowed: false,
            liveReadOnlyAllowed: true,
            executionReason: 'خواندن سفارش رسمی؛ اما سفارش واقعی وجود ندارد.',
            payloadSemanticsVerified: true,
            payloadUncertainty: '',
            wrapperBehavior: '',
            destination: 'official',
          },
          result: null,
          executionNote:
            'ساختار مسیر جزئیات سفارش با شناسهٔ نمونه ساخته شد؛ سفارش واقعی ایجاد نشده و تأیید واقعی ممکن نیست.',
        }),
      ],
      limitations: [
        'سفارش واقعی ایجاد نشده و اتصال Invoice/Factor به سفارش مشتری UNVERIFIED است.',
      ],
      unresolvedNotice:
        'ایجاد سفارش مشتری و اتصال شناسه‌ها به پرداخت هنوز تأیید نشده است.',
    },
  ];
}

export function makeSummary(): CheckoutWorkflowSummary {
  return {
    title: FINAL_TITLE,
    achievements: [
      'مسیر API داخلی سبد خرید شناسایی شد.',
      'ساخت درخواست افزودن محصول به سبد پیاده‌سازی شد.',
      'ساختار درخواست پرداخت کیف پول استخراج و پیاده‌سازی شد.',
      'درخواست پرداخت با کیف پول در محیط Mock آزمایش شد.',
    ],
    limitations: [
      'تغییر واقعی سبد خرید اجرا نشده است.',
      'تبدیل Factor به Invoice قابل پرداخت هنوز تأیید نشده است.',
      'پرداخت واقعی با کیف پول انجام نشده است.',
      'ثبت سفارش واقعی و تسویه آن تأیید نشده است.',
    ],
    finalMessage: FINAL_MESSAGE,
    counts: {
      stagesTotal: 7,
      stagesCompleted: 6,
      stagesUnverified: 1,
      operationsPrepared: 12,
      mockExecutions: 3,
      previewOnlyOperations: 9,
      liveExecutions: 0,
      realBasalamRequests: 0,
      realBasketMutations: 0,
      realPayments: 0,
      endpointsReferenced: 11,
    },
    evidence: 'MOCK TESTED',
    realPurchaseCompleted: false,
    realPaymentConfirmed: false,
    unresolvedTransitions: ['factor_to_payable_invoice', 'invoice_to_customer_order'],
  };
}

export function makeSession(options: {
  sessionId?: string;
  completedStages?: number;
  product?: CheckoutWorkflowProduct;
} = {}): CheckoutWorkflowSession {
  const product = options.product ?? makeProduct();
  const completedStages = Math.max(
    1,
    Math.min(WORKFLOW_STAGE_IDS.length, options.completedStages ?? 1),
  );
  const baseStages = makeStages(product);
  const stages = baseStages.map((stage, index) =>
    index < completedStages
      ? stage
      : {
          ...stage,
          status: 'pending',
          eventMessage: '',
          explanation: '',
          operations: [],
          limitations: [],
          unresolvedNotice: null,
          technicalDetails: {},
        },
  );
  const completed = completedStages >= WORKFLOW_STAGE_IDS.length;
  return {
    sessionId: options.sessionId ?? 'wf_test_session',
    workflow: 'purchase-investigation',
    title: 'روند بررسی خرید',
    subtitle:
      'در حال بررسی مسیر ثبت سفارش و آماده‌سازی درخواست‌های خرید...',
    status: completed ? 'completed' : 'in_progress',
    completed,
    totalStages: WORKFLOW_STAGE_IDS.length,
    completedStages,
    nextStageId: completed ? null : WORKFLOW_STAGE_IDS[completedStages],
    product,
    stages,
    summary: completed ? makeSummary() : null,
  };
}
