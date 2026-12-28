# گزارش فاز ۰ — بررسی API باسلام

- زمان اجرا: 2026-12-28T21:56:43.247463900Z
- آدرس پایه: `https://openapi.basalam.com`
- `BASALAM_TOKEN` تنظیم شده: خیر
- تعداد فراخوانی‌های انجام‌شده: 6 از حداکثر 12
- واحد پول پیکربندی‌شده: `UNKNOWN`

## نتیجه کلی

**هیچ فراخوانی موفقی انجام نشد.** این گزارش صادقانه وضعیت فعلی محیط را نشان می‌دهد و هیچ شکلی از پاسخ API حدس زده نشده است. تا زمانی که پاسخ واقعی دریافت نشود، شکل پاسخ جست‌وجو، فاکتورها، سبد خرید و واحد پول تأیید نشده باقی می‌ماند.

## فراخوانی‌ها

| مرحله | درخواست | وضعیت | زمان (ms) | خلاصه شکل پاسخ / خطا |
|---|---|---|---|---|
| 01-search | `POST /v1/products/search` | خطا | 10179 | HttpConnectTimeoutException: HTTP connect timed out |
| 04-users-me | `GET /v1/users/me` | خطا | 10014 | HttpConnectTimeoutException: HTTP connect timed out |
| 05-wallet-balance | `-` | رد شد | 0 | skipped: user id from /v1/users/me is unavailable |
| 06-baskets | `GET /v1/baskets` | خطا | 10007 | HttpConnectTimeoutException: HTTP connect timed out |
| 07-invoices-unpaid | `GET /v1/invoices/unpaid` | خطا | 10009 | HttpConnectTimeoutException: HTTP connect timed out |
| 08-invoices-payable | `GET /v1/invoices/payable` | خطا | 10010 | HttpConnectTimeoutException: HTTP connect timed out |
| 09-customer-orders | `GET /v1/customer-orders` | خطا | 10005 | HttpConnectTimeoutException: HTTP connect timed out |

## شکل پاسخ جست‌وجو و واحد پول

- پاسخ جست‌وجو دریافت نشد؛ شکل پاسخ و واحد پول **تأیید نشده** است.
- برای مقایسه قیمت، پس از دسترسی به API دو لینک محصول و قیمت خام آن‌ها اینجا ثبت می‌شود.

## احراز هویت و دسترسی‌ها

- نتیجه `/v1/users/me`: ناموفق (HttpConnectTimeoutException: HTTP connect timed out)
- نتیجه کیف پول: رد شد (skipped: user id from /v1/users/me is unavailable)
- نتیجه فاکتورهای پرداخت‌نشده: ناموفق (HttpConnectTimeoutException: HTTP connect timed out)
- نتیجه فاکتورهای قابل پرداخت: ناموفق (HttpConnectTimeoutException: HTTP connect timed out)
- نتیجه سفارش‌های مشتری: ناموفق (HttpConnectTimeoutException: HTTP connect timed out)
- دسترسی `customer.order.read` و `customer.wallet.read` تنها زمانی قابل تأیید است که توکن معتبر تنظیم شود.

## سبد خرید و فاکتورها

- سبد خرید: نامشخص — HttpConnectTimeoutException: HTTP connect timed out
- فاکتور پرداخت‌نشده: نامشخص — HttpConnectTimeoutException: HTTP connect timed out
- فاکتور قابل پرداخت: نامشخص — HttpConnectTimeoutException: HTTP connect timed out
- در صورت موفقیت، نمونه‌های پاک‌سازی‌شده در `fixtures/phase0/` ذخیره می‌شوند.

## قابلیت Tool Calling مدل زبانی

- وضعیت: `not_verified`
- توضیح: LLM_BASE_URL / LLM_API_KEY / LLM_MODEL are not all set.
- زمان پاسخ: 0 ms

## طراحی پیشنهادی (پس از تأیید فاز ۰)

1. جست‌وجو با ابزارهای تایپ‌دار و اعتبارسنجی آرگومان‌ها؛ حذف کالاهای ناموجود، گران‌تر از بودجه، غیرقابل‌فروش و تکراری در کد؛ سقف ۱۰۰ محصول یکتا و حدود ۲۰ رکورد فشرده برای LLM.
2. دریافت جزئیات حداکثر ۵ محصول و پیشنهاد حداکثر ۳ محصول با دلیل فارسی؛ مهلت نرم ۴۵ ثانیه و سخت ۹۰ ثانیه بدون احتساب انتظار کاربر.
3. پرداخت فقط پس از کلیک تأیید کاربر و بسته به شناسه و مبلغ دقیق فاکتور؛ پرداخت واقعی به‌صورت پیش‌فرض خاموش و در نبود تنظیمات تأییدشده مسدود است.
4. حالت نمایشی پیش‌فرض برای دمو بدون هیچ فراخوانی نوشتنی.

## وضعیت فاز ۰

- **تأیید فاز ۰ نیازمند اجرای مجدد این probe با `BASALAM_TOKEN` معتبر و دسترسی شبکه به `openapi.basalam.com` است.**
- تا آن زمان، پرداخت واقعی عمداً fail-closed است و هیچ endpoint حدس‌زده‌شده‌ای استفاده نمی‌شود.
