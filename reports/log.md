# گزارش پیشرفت پروژه

## 2026-12-29 — فاز ۰ (Probe) — مسدود در محیط، گزارش صادقانه ثبت شد

- `reports/BUILD_PROMPT.md`، `reports/API_REPORT.md` و بخش‌های لازم `reports/openai_document.json` بررسی شدند.
- `Phase0Probe` پیاده‌سازی شد: حداکثر ۱۲ فراخوانی فقط‌خواندنی از فهرست مجاز، ذخیرهٔ fixtureهای redacted در `fixtures/phase0/`، تولید `reports/PHASE0_REPORT.md`، بدون چاپ/ذخیرهٔ رازها.
- اجرای Probe با `mvn -q compile exec:java "-Dexec.args=probe"`:
  - `BASALAM_TOKEN` تنظیم نبود.
  - هر ۶ فراخوانی انجام‌شده (`POST /v1/products/search`، `GET /v1/users/me`، `GET /v1/baskets`، `GET /v1/invoices/unpaid`، `GET /v1/invoices/payable`، `GET /v1/customer-orders`) با `HttpConnectTimeoutException` (حدود ۱۰ ثانیه هرکدام) ناموفق شدند.
  - ۶ فراخوانی باقی‌مانده (جزئیات محصول، ارسال، کیف پول) به دلیل نبود شناسهٔ محصول/کاربر و بودجهٔ ۱۲تایی probe انجام نشدند.
  - `LLM_BASE_URL`، `LLM_API_KEY` و `LLM_MODEL` تنظیم نبودند؛ بررسی tool calling انجام نشد (`not_verified`).
- نتیجه: شکل پاسخ‌ها، واحد پول، scopeها و امکان ساخت فاکتور خوانا از طریق ثبت دستی سفارش **تأیید نشده** است. پرداخت واقعی عمداً fail-closed است.
- فایل‌ها: `reports/PHASE0_REPORT.md`، `fixtures/phase0/` (خالی چون هیچ پاسخی دریافت نشد).

## 2026-12-29 — فاز ۱: عامل جست‌وجو و رابط وب

- `AppConfig` با خواندن همهٔ تنظیمات از متغیرهای محیطی و redaction رازها.
- `AllowList` و `HttpBasalamApi`: فقط endpointهای مجاز، بدون `/expenses` و بدون vendor/admin؛ retry/backoff فقط برای خواندن‌های امن؛ عدم retry پرداخت؛ عدم دنبال‌کردن redirect؛ پارس محافظه‌کارانه با fallback جست‌وجو به `/v2/products`.
- `LlmClient` و `OpenAiCompatibleLlmClient`: chat completions سازگار با OpenAI + tool calling؛ کلید فقط در هدر Authorization.
- `ShoppingAgent` و `AgentSession`:
  - ماشین حالت `UNDERSTAND → SEARCH_LOOP → PRESENT → SELECTED → CHECKOUT → CONFIRM_PAYMENT → PAY → VERIFY → DONE / FAILED`.
  - ابزارهای تایپ‌دار: `search_products`، `list_categories`، `get_product_details`، `get_shipping_info`، `ask_user`، `recommend`؛ اعتبارسنجی کامل آرگومان‌ها.
  - فیلتر در کد: ناموجود، گران‌تر از بودجه، غیرقابل‌فروش، تکراری؛ سقف ۱۰۰ محصول یکتا، ۲۰ رکورد فشرده، حداکثر ۵ دریافت جزئیات موازی، حداکثر ۳ پیشنهاد با دلیل فارسی.
  - مهلت نرم ۴۵ ثانیه / سخت ۹۰ ثانیه با `Deadline` که انتظار کاربر را حذف می‌کند؛ سقف دورهای LLM قابل تنظیم؛ در پایان با بهترین نتایج موجود تمام می‌شود و هرگز نتیجهٔ بی‌ربط اضافه نمی‌کند.
  - تاریخچهٔ کامل نشست شامل روشن‌سازی/انتخاب/تأیید؛ درخواست جدید تاریخچه را پاک می‌کند.
  - پرامپت سیستم و ترافیک ابزار انگلیسی، پرس‌وجوها و پاسخ‌های کاربر فارسی؛ متن فروشنده به‌عنوان داده.
- `WebServer` و `src/main/resources/web/index.html`: صفحهٔ RTL فارسی فقط روی `127.0.0.1`، کارت محصول (تصویر/عنوان/قیمت/امتیاز/دلیل/لینک)، پیام‌های پیشرفت، سؤال روشن‌کننده، پنل خرید/فاکتور/تأیید/بررسی وضعیت، درج امن همهٔ متن‌ها با `textContent`، URL فقط http/https، CSP و nosniff.
- بنر «حالت نمایشی — خرید واقعی انجام نمی‌شود» در حالت mock از اولین رندر سرور نمایش داده می‌شود.

## 2026-12-29 — فاز ۲: پرداخت و دروازه‌های خرید

- `CheckoutGateway` با دو پیاده‌سازی:
  - `MockCheckoutGateway`: شبیه‌سازی سبد/سفارش/فاکتور/کیف پول/پرداخت با صفر درخواست نوشتنی؛ شناسهٔ فاکتور یکتا در هر بار.
  - `ManualCheckoutGateway` (پیش‌فرض): نمایش لینک محصول و دستور ثبت دستی سفارش بدون پرداخت؛ خواندن موازی فاکتورهای unpaid/payable، تطبیق با محصول، خواندن کیف پول از `/users/me` و `/balance`، پرداخت فقط در صورت آمادگی کامل تنظیمات، تأیید پرداخت فقط با خواندن وضعیت (عدم حضور فاکتور در unpaid/payable + سفارش پرداخت‌شدهٔ جدید با محصول و مبلغ منطبق).
- `PaymentService`:
  - تأییدیهٔ تصادفی گره‌خورده به `session + invoice id + amount + product id` با TTL.
  - رد تأیید نامعتبر/منقضی/تغییر فاکتور یا مبلغ با نیاز به تأیید مجدد؛ مصرف یک‌بارهٔ تأییدیه.
  - بررسی تکراری‌بودن تلاش پرداخت، آمادگی پرداخت واقعی (fail-closed)، سقف `MAX_PAYMENT_AMOUNT` و بودجهٔ کاربر با واحد پول.
  - ثبت لاگ JSONL قبل از فراخوانی پرداخت؛ بدون retry خودکار؛ پس از timeout/خطا فقط خواندن وضعیت؛ گزارش موفقیت فقط با تأیید خواندنی؛ پشتیبانی از redirect و بررسی بعدی.
  - در حالت mock، لاگ با نام `mock-<PAYMENT_LOG_PATH>` نوشته می‌شود.
- `ShoppingAgent.confirmPayment` پیش از پرداخت واقعی فاکتور را دوباره می‌خواند و در صورت تغییر شناسه/مبلغ، تأیید مجدد می‌خواهد؛ وضعیت فقط پس از عبور از همهٔ گاردها به `PAY` می‌رود.

## 2026-12-29 — فاز ۳: تست‌ها و مستندات

- ۶۸ تست JUnit 5 با fixtureهای مصنوعی و fakeها اضافه شد: `BudgetParserTest`، `PriceUnitTest`، `AllowListTest`، `EscapingAndRedactionTest`، `DeadlineAndStateTest`، `AgentSearchTest`، `PaymentFlowTest`، `ManualCheckoutGatewayTest`، `HttpBasalamApiTest`، `LlmClientTest`، `WebServerTest`.
- اجرای `mvn clean test`: **۶۸ تست، ۰ خطا، ۰ شکست** (BUILD SUCCESS).
- README فارسی با راه‌اندازی، نمودار معماری، اسکریپت دمو، فهرست صادقانهٔ بخش‌های واقعی/شبیه‌سازی‌شده/غایب نوشته شد.
- اصلاحات ضمن تست: محاسبهٔ محافظه‌کارانهٔ بودجه در واحد ریال، نرمال‌سازی مقادیر null در `LlmUsage`، پیام fallback شامل «بهترین نتایج»، نمایش بنر mock از ابتدا.

## کارهای باقی‌مانده / مسدود

- اجرای مجدد Probe فاز ۰ با `BASALAM_TOKEN` معتبر و دسترسی شبکه به `openapi.basalam.com`؛ سپس تأیید شکل پاسخ‌ها، واحد پول (با دو لینک محصول و قیمت خام)، scopeها، خوانا بودن فاکتور و پشتیبانی tool calling مدل.
- پس از تأیید فاز ۰: تنظیم `BASALAM_PRICE_UNIT`، `BASALAM_PAY_DRIVER`، `BASALAM_PAYMENT_CALLBACK` و `MAX_PAYMENT_AMOUNT` بر اساس واقعیت API؛ تا آن زمان پرداخت واقعی fail-closed می‌ماند.
- اجرای زندهٔ سه درخواست نمونه (فقط جست‌وجو) و ثبت زمان/مصرف توکن — مسدود به دلیل نبود `LLM_*` و دسترسی باسلام.
- هیچ commit یا پرداخت واقعی‌ای انجام نشده است.
