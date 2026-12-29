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

## 2026-12-29 — جایگزینی OpenRouter با FreeModel به‌عنوان ارائه‌دهندهٔ فعال LLM

- **چرا OpenRouter جایگزین شد:** پیکربندی قبلی یک endpoint عمومی سازگار با OpenAI (از جمله OpenRouter) با متغیرهای عمومی `LLM_BASE_URL`/`LLM_API_KEY`/`LLM_MODEL` بود. FreeModel به‌دلیل پلن رایگان ۱٬۰۰۰٬۰۰۰ توکن در هر ۳۰ روز، endpoint سازگار با OpenAI در `https://freemodel.in/v1`، وجود مدل رایگان `glm-5.3-flash` با قابلیت Tools/JSON mode/Streaming و سادگی تنظیم با یک کلید Free Tier (`fm_...`) انتخاب شد.
- **پیکربندی فعال:** `LLM_PROVIDER=freemodel`، `FREEMODEL_BASE_URL=https://freemodel.in/v1`، endpoint `POST /v1/chat/completions`، مدل دقیق `glm-5.3-flash`، احراز هویت `Authorization: Bearer <FREEMODEL_API_KEY>`. در `.env` و `.env.example` ساختار خواسته‌شده به همراه همهٔ متغیرهای قبلی Agent (`BASALAM_ACCESS_TOKEN`/`BASALAM_REFRESH_TOKEN` و سازگاری با `BASALAM_TOKEN` قدیمی، `CHECKOUT_MODE`، تنظیمات پرداخت، مهلت‌ها، سقف‌ها و غیره) قرار داده شد. `.env` در `.gitignore` اضافه شد و با `git check-ignore` تأیید شد. هیچ رازی hardcode یا چاپ نمی‌شود.
- **بارگذاری `.env`:** `DotEnv` بدون وابستگی جدید فایل `.env` را می‌خواند؛ متغیرهای واقعی محیط بر فایل اولویت دارند. `AppConfig.fromEnv(Map)` نیز برای تست‌پذیری اضافه شد.
- **معماری ارائه‌دهنده‌مستقل:** `ShoppingAgent`/`AgentSession`/ابزارها همچنان فقط به `LlmClient` وابسته‌اند. `LlmProviders` بر اساس `LLM_PROVIDER` پیاده‌سازی مناسب را انتخاب می‌کند: `FreeModelLlmClient` (ارث‌بری از کلاینت OpenAI-compatible موجود بدون abstraction تکراری) یا `OpenAiCompatibleLlmClient` برای `openai-compatible`. ارائه‌دهندهٔ ناشناخته صریحاً خطا می‌دهد؛ هیچ fallback بی‌صدایی به مدل/ارائه‌دهندهٔ دیگر نیست.
- **اعتبارسنجی startup و تست اتصال:** `Main` در شروع provider/model/base URL و وضعیت «configured/missing» کلید را بدون چاپ مقدار نشان می‌دهد و اعتبارسنجی محلی (وجود کلید، پیشوند `fm_`، whitespace) انجام می‌دهد؛ در startup عادی درخواست شبکه‌ای اضافه نمی‌فرستد. `FreeModelConnectivityCheck` (`mvn -q compile exec:java "-Dexec.args=connectivity"`) یک درخواست حداقلی Chat Completions، یک چرخهٔ دو مرحله‌ای tool calling و در صورت وجود scope `models:read` بررسی `GET /v1/models` را انجام می‌دهد. تست JUnit زندهٔ `FreeModelLiveConnectivityTest` فقط با `RUN_FREEMODEL_LIVE_TEST=true` اجرا می‌شود.
- **سازگاری Tool Calling:** پیام‌های system/user/assistant (شامل `content: null` و `tool_calls` با id/name/arguments رشته‌ای) و tool (با `tool_call_id`)، تعریف `tools`، `tool_choice`، چند tool call موازی، `response_format: {"type":"json_object"}` و حفظ کامل تاریخچهٔ نشست پشتیبانی و در تست‌ها بررسی شدند. پارس پاسخ متنی، JSON ساختاریافته، چند tool call و usage اضافه شد.
- **مدیریت خطا:** خطاهای 401 (احراز هویت)، 402 (تمام‌شدن توکن‌های پلن رایگان)، 403 (دسترسی/scope)، 404 (مدل نامعتبر)، 429 (نرخ)، 5xx و timeout اتصال/درخواست با پارس شکل `error.code/message/type` به `LlmException` با status/errorCode تبدیل می‌شوند؛ کلید در پیام خطا redacted می‌شود؛ retry خودکار LLM انجام نمی‌شود و مدل عوض نمی‌شود.
- **سازگاری Java 17:** `pom.xml` از `--release 21` به `--release 17` تغییر کرد؛ virtual threadها با thread pool معمولی و shutdown در `finally` جایگزین شدند. کامپایل با JDK 17 موفق بود.
- **تست‌ها:** تست‌های جدید `FreeModelLlmClientTest` (۱۲ تست)، `FreeModelToolCallingIntegrationTest` (تست یکپارچهٔ ۴ دور متوالی tool calling با HTTP جعلی) و `FreeModelLiveConnectivityTest` (gated) اضافه شد. اجرای `mvn clean test`: **۸۲ تست، ۰ خطا، ۰ شکست، ۱ skip** (BUILD SUCCESS)؛ ۸۱ تست بدون شبکه pass و تست زنده به‌دلیل نبود کلید skip شد.
- **وضعیت اتصال واقعی:** اجرای `mvn -q compile exec:java "-Dexec.args=connectivity"` با خطای `FREEMODEL_API_KEY is missing` متوقف شد چون در `.env` کلید خالی است و متغیر محیطی هم تنظیم نیست. بنابراین **اتصال واقعی به FreeModel و tool calling زنده هنوز تأیید نشده‌اند**. کافی است کلید Free Tier در `FREEMODEL_API_KEY` فایل `.env` قرار گیرد و همان دستور دوباره اجرا شود.
- **محدودیت‌های باقی‌مانده:** تأیید زندهٔ FreeModel/مدل و scope `models:read` نیازمند کلید کاربر است؛ محدودیت‌های پلن رایگان (۳۰ درخواست/دقیقه، ۴۰۰K توکن/دقیقه، ۳ درخواست هم‌زمان، ۱M توکن/۳۰ روز) و خطاهای 402/429/503 بدون fallback باید در استفادهٔ واقعی مدیریت شوند؛ `BASALAM_REFRESH_TOKEN` فقط ذخیره می‌شود و جریان refresh پیاده‌سازی نشده؛ محدودیت‌های تأییدنشدهٔ API باسلام و فاز ۰ و fail-closed بودن پرداخت واقعی همچنان پابرجاست. هیچ پرداخت یا خرید واقعی و هیچ commit انجام نشد.

## 2026-12-29 — ممیزی یکپارچگی API باسلام (فقط سند و گزارش؛ بدون تغییر کد)

- سند کامل `reports/openai_document.json` (Basalam OpenAPI Gateway v1.0.0، OpenAPI 3.1.0) و کد فعلی بررسی شد؛ گزارش کامل در `reports/BASALAM_API_AUDIT.md` ثبت شد. هیچ درخواست شبکه‌ای، خرید/سبد/سفارش/پرداخت یا تغییر کد انجام نشد.
- **وضعیت موجود:** `HttpBasalamApi` با AllowList، هدر Bearer اختیاری، retry فقط برای خواندن‌های امن و بدون refresh؛ `getMe()` روی `GET /v1/users/me` با هدر `with-out-vendor: true`؛ جست‌وجو با `POST /v1/products/search` (`q`/`rows`/`start`) و fallback به `GET /v2/products`؛ دسته‌ها با `GET /v1/categories`. `BASALAM_REFRESH_TOKEN` فقط بارگذاری می‌شود و هیچ مصرف‌کننده‌ای ندارد. `BASALAM_TOKEN` بر `BASALAM_ACCESS_TOKEN` اولویت دارد.
- **endpointهای مستند مرتبط:** `GET /v1/users/me` (security=`HTTPBearer`، هدر اختیاری `with-out-vendor`، پاسخ `PrivateUserResponse`)؛ `POST /v1/products/search` (بدنه `ProductSearchModel`؛ پاسخ 200 بدون schema یعنی `{}`)؛ `GET /v2/products` (صفحه‌بندی cursor) و `GET /v1/products` (صفحه‌بندی page)؛ `GET /v1/categories`، `GET /v1/categories/{category_id}` و `GET /v1/categories/{category_id}/attributes`.
- **خلأها:** endpoint/مدل/سند token refresh وجود ندارد و نباید حدس زده شود؛ اعتبارسنجی توکن در startup/جریان مستقل وجود ندارد؛ fallback `/v2/products` از `cursor`/`next_cursor` پشتیبانی نمی‌کند؛ category detail/attributes پیاده‌سازی نشده؛ Phase 0 قبلی به‌دلیل timeout هیچ پاسخ زنده‌ای نداشته است.
- **ابهام‌ها:** `security` سطح بالا و اکثر endpointها غایب است؛ پاسخ جست‌وجو نامشخص است؛ 401/403 برای users/me و search/categories مستند نیست؛ scope `customer.wallet.read` در JSON نیست و فقط `customer.order.read` در توضیحات سفارش‌ها آمده؛ اولویت `BASALAM_TOKEN`/`BASALAM_ACCESS_TOKEN` باید روشن شود.
- **ترتیب پیشنهادی:** تأیید کاربر → اعتبارسنجی فقط‌خواندنی با `GET /v1/users/me` → تثبیت شکل پاسخ جست‌وجو با نمونه زندهٔ پاک‌سازی‌شده → تکمیل fallback/cursor و دسته‌ها در صورت نیاز → تعویق refresh تا مستندات رسمی → تست و مستندات. منتظر تأیید هستم؛ هیچ کدی تغییر نکرده است.

## 2026-12-29 — برنامهٔ پیاده‌سازی احراز هویت باسلام (فقط برنامه‌ریزی؛ بدون تغییر کد)

- گزارش کامل در `reports/BASALAM_AUTH_IMPLEMENTATION_PLAN.md` ایجاد شد. سند کامل `reports/openai_document.json` (تنها نسخهٔ موجود؛ در ریشهٔ پروژه نیست) و فایل‌های auth/config/API/client/tests بررسی شدند. هیچ کد Java، `pom.xml`، فایل پیکربندی یا `.env` تغییر نکرد و هیچ درخواست شبکه‌ای/خرید/سبد/سفارش/پرداختی انجام نشد.
- **جریان مستند:** فقط `HTTPBearer` با `Authorization: Bearer <access-token>` و اعتبارسنجی از طریق `GET /v1/users/me` (هدر اختیاری `with-out-vendor` boolean، پیش‌فرض false؛ پاسخ `PrivateUserResponse`). endpoint یا schema برای صدور/ورود/refresh/oauth وجود ندارد؛ `BASALAM_REFRESH_TOKEN` فقط بارگذاری می‌شود و نباید ارسال شود. انتقال refresh token، چرخش (rotation)، انقضا و تمایز توکن منقضی از نامعتبر همگی `NOT FOUND` هستند.
- **خطاهای احراز هویت:** فقط ۱۰ operation سفارش/بسته دارای پاسخ‌های مستند `401` (`AuthenticationResponse`: `http_status`، `message`، `errors[{code,message,fields}]`) و `403` (`AuthorizationResponse`) هستند؛ برای `GET /v1/users/me` و بیشتر endpointهای خریدار `401/403` مستند نیست و خطای مجزای expired وجود ندارد.
- **وضعیت موجود:** بارگذاری `.env`/محیط و redaction پیاده‌سازی شده؛ `HttpBasalamApi` هدر Bearer را در صورت وجود توکن می‌فرستد، `401` را `AUTH` و `403` را `FORBIDDEN` می‌کند و retry نمی‌کند؛ `getMe()` روی `GET /v1/users/me` کار می‌کند. کمبودها: ورودی/دستور مستقل اعتبارسنجی توکن، خطای قطعی برای نبود اعتبارنامه در endpointهای صریح `HTTPBearer`، شفاف‌سازی precedence بین `BASALAM_ACCESS_TOKEN`/`BASALAM_TOKEN` و تست‌های auth/redaction/gated live.
- **تصمیم پیشنهادی:** `BASALAM_ACCESS_TOKEN` متغیر اصلی و `BASALAM_TOKEN` fallback سازگاری باشد؛ refresh تا دریافت مستندات رسمی پیاده‌سازی نشود و `401` بدون refresh/retry به‌صورت fail-closed بماند. تست‌های unit با سرور محلی/توکن‌های جعلی اجرا می‌شوند؛ تست live فقط با gate صریح `RUN_BASALAM_LIVE_TEST=true` و تنها `GET /v1/users/me`.
- **گام اول پیشنهادی پس از تأیید:** شفاف‌سازی بارگذاری اعتبارنامه و precedence در `AppConfig`/هشدارهای `Main`/مستندات و افزودن تست‌های config/redaction؛ سپس fail-fast برای نبود توکن، دستور `auth-check` فقط‌خواندنی و تست live gated. منتظر تأیید صریح برای هر تغییر کد هستم.

## 2026-12-29 — پیاده‌سازی گام اول احراز هویت باسلام (`GET /v1/users/me`)

- **پیکربندی:** `BASALAM_ACCESS_TOKEN` متغیر canonical شد و `BASALAM_TOKEN` فقط در صورت خالی‌بودن آن به‌عنوان fallback قدیمی استفاده می‌شود؛ اگر هر دو تنظیم باشند canonical اولویت دارد و هشدار legacy بدون چاپ مقدار داده می‌شود. `BASALAM_REFRESH_TOKEN` فقط بارگذاری می‌شود، در `toString`/هشدارها/خروجی چاپ نمی‌شود و هیچ مصرف شبکه‌ای ندارد.
- **کلاینت و endpoint:** `HttpBasalamApi.getMe()` و `getWalletBalance()` برای endpointهای مستند `HTTPBearer` در نبود/خالی‌بودن توکن پیش از هر درخواست با `BasalamException.Kind.CONFIG` متوقف می‌شوند. `getMe()` فقط `GET /v1/users/me` را با `Authorization: Bearer` و هدر مستند `with-out-vendor: true` صدا می‌زند و فقط `id`/`name` را پارس می‌کند. خطاهای `401`/`403` بدون retry و بدون افشای توکن/refresh/body نگاشت می‌شوند؛ خطای parse نیز cause حاوی snippet پاسخ را نگه نمی‌دارد.
- **بررسی فقط‌خواندنی:** `BasalamAuthCheck` و `Main auth-check` اضافه شد؛ فقط `GET /v1/users/me` را صدا می‌زند و خروجی امن (بدون توکن، پاسخ خام یا فیلدهای حساس) و کد خروج غیرصفر در خطا دارد. `AllowList` همچنان مسیرهای حدسی token/refresh را رد می‌کند.
- **refresh:** هیچ endpoint/فراخوانی/retry خودکار refresh اضافه نشد؛ `BASALAM_REFRESH_TOKEN` بی‌اثر است چون سند OpenAPI قرارداد refresh را تعریف نمی‌کند و `401` به‌صورت fail-closed می‌ماند.
- **تست‌ها:** `BasalamAuthConfigTest`، `BasalamAuthCheckTest`، `BasalamLiveAuthTest` (gated با `RUN_BASALAM_LIVE_TEST=true`) و تست‌های `HttpBasalamApiTest`/`AllowListTest` اضافه/تکمیل شدند. `mvn clean test`: **۹۹ تست، ۰ خطا، ۰ شکست، ۲ skip** (`FreeModelLiveConnectivityTest` و `BasalamLiveAuthTest`) و BUILD SUCCESS؛ ۹۷ تست محلی بدون شبکه/پرداخت واقعی pass شدند. `mvn -q compile` نیز BUILD SUCCESS است. تست زندهٔ باسلام در این محیط اجرا نشد و همچنان نیازمند توکن معتبر/دسترسی شبکه است.
- **مستندات:** `.env.example`، `README.md`، هشدار/راهنمای `Main`، برچسب‌های `Phase0Probe` و `ShoppingAgent` به‌روزرسانی شدند و بخش «Implementation status» به `reports/BASALAM_AUTH_IMPLEMENTATION_PLAN.md` اضافه شد. `pom.xml`، Java 17، معماری ارائه‌دهنده‌مستقل LLM و `.env` تغییر نکردند؛ هیچ درخواست سبد/سفارش/خرید/پرداخت واقعی انجام نشد.
