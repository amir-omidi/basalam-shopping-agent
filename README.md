# دستیار خرید هدیه باسلام (Java 17)

یک دستیار خرید هدیهٔ فارسی‌زبان که درخواست کاربر را می‌فهمد، با حلقهٔ LLM و ابزارهای تایپ‌دار در کاتالوگ باسلام جست‌وجو می‌کند، محصولات را در کد فیلتر و مقایسه می‌کند، پیشنهادهای فارسی می‌دهد و خرید را تا پرداخت همراهی می‌کند. رابط کاربری یک صفحهٔ محلی راست‌به‌چپ فارسی است که فقط روی `127.0.0.1` سرو می‌شود.

> **وضعیت صادقانه:** ارائه‌دهندهٔ فعال LLM اکنون **FreeModel** با مدل `glm-5.3-flash` است و کلاینت، انتخاب ارائه‌دهنده از طریق پیکربندی، مدیریت خطاها و تست‌های ساخت درخواست/tool calling با HTTP جعلی آماده و سبز هستند. اما در محیط فعلی `FREEMODEL_API_KEY` خالی بود؛ بنابراین اتصال واقعی به FreeModel و tool calling زنده **هنوز تأیید نشده** است. جریان احراز هویت باسلام (بررسی توکن با `GET /v1/users/me`، precedence متغیرها، گارد نبود توکن و دستور `auth-check`) پیاده‌سازی و با تست‌های محلی تأیید شده است؛ اما اتصال HTTPS به `openapi.basalam.com` در Probe فاز ۰ timeout شد و تست زندهٔ احراز هویت باسلام هنوز اجرا نشده است. جزئیات در `reports/PHASE0_REPORT.md` و `reports/log.md` ثبت شده است. پرداخت واقعی به‌صورت پیش‌فرض fail-closed است.

## پیش‌نیازها

- Java 17 (کد با `--release 17` کامپایل می‌شود)
- Maven 3.9+
- بدون Spring، Hibernate، پایگاه داده یا فریم‌ورک agent؛ فقط `java.net.http.HttpClient`، Jackson و JUnit 5

## راه‌اندازی FreeModel

تنظیمات از فایل `.env` در ریشهٔ پروژه خوانده می‌شود (متغیرهای واقعی محیط بر `.env` اولویت دارند). `.env` در `.gitignore` است و هرگز باید commit شود.

1. اگر `.env` ندارید، از `.env.example` کپی بگیرید.
2. کلید Free Tier خود را از داشبورد FreeModel (کلیدهایی با پیشوند `fm_`) فقط در خط `FREEMODEL_API_KEY=` در `.env` قرار دهید.
3. پیکربندی پیش‌فرض ارائه‌دهنده از قبل فعال است:

```dotenv
LLM_PROVIDER=freemodel
FREEMODEL_BASE_URL=https://freemodel.in/v1
FREEMODEL_API_KEY=
FREEMODEL_MODEL=glm-5.3-flash
```

در PowerShell می‌توانید به‌جای ویرایش فایل، متغیر محیطی هم تنظیم کنید (مقدار محیطی بر `.env` اولویت دارد):

```powershell
$env:FREEMODEL_API_KEY = "fm_your_free_tier_key"
```

## احراز هویت باسلام

- متغیر اصلی (canonical) `BASALAM_ACCESS_TOKEN` است. `BASALAM_TOKEN` فقط برای سازگاری نگه داشته شده و تنها زمانی استفاده می‌شود که `BASALAM_ACCESS_TOKEN` خالی باشد؛ اگر هر دو تنظیم شوند، `BASALAM_ACCESS_TOKEN` اولویت دارد و در startup دربارهٔ متغیر قدیمی هشدار داده می‌شود. مقدار هیچ‌کدام چاپ نمی‌شود.
- endpoint تأیید هویت `GET https://openapi.basalam.com/v1/users/me` است؛ کلاینت هدر `Authorization: Bearer <access-token>` و هدر اختیاری مستند `with-out-vendor: true` را می‌فرستد و فقط `id` و `name` را از پاسخ `PrivateUserResponse` می‌خواند. در نبود یا خالی‌بودن توکن، endpointهای مستند `HTTPBearer` پیش از هر درخواست شبکه‌ای با `BasalamException.Kind.CONFIG` متوقف می‌شوند.
- خطای HTTP `401` به `AUTH` و `403` به `FORBIDDEN` نگاشت می‌شود؛ هیچ‌کدام retry نمی‌شوند و بدنهٔ پاسخ خطا در exception یا خروجی چاپ نمی‌شود.
- **محدودیت refresh:** سند OpenAPI هیچ endpoint یا schema برای refresh توکن ندارد. بنابراین `BASALAM_REFRESH_TOKEN` بارگذاری می‌شود اما استفاده نمی‌شود، هیچ endpoint حدسی صدا زده نمی‌شود و پس از `401` هیچ retry یا refresh خودکاری انجام نمی‌شود. تا ارائهٔ مستندات رسمی refresh، این رفتار عمدی و fail-closed است.
- بررسی دستی فقط‌خواندنی (فقط `GET /v1/users/me`؛ توکن و پاسخ خام چاپ نمی‌شوند و در صورت خطا کد خروج غیرصفر می‌دهد):

```powershell
mvn -q compile exec:java "-Dexec.args=auth-check"
```

- تست JUnit زنده به‌صورت پیش‌فرض skip می‌شود و فقط با gate صریح اجرا می‌شود؛ به توکن معتبر در `.env`/محیط و دسترسی شبکه نیاز دارد و فقط یک `GET /v1/users/me` می‌فرستد:

```powershell
$env:RUN_BASALAM_LIVE_TEST = "true"
mvn -q -Dtest=BasalamLiveAuthTest test
```

## اجرا

### ۱) دموی نمایشی (Mock) — بدون هیچ درخواست نوشتنی به باسلام

```powershell
$env:CHECKOUT_MODE = "mock"
mvn -q compile exec:java
```

سپس در مرورگر `http://127.0.0.1:8080` را باز کنید. در حالت mock، نوار دائمی «حالت نمایشی — خرید واقعی انجام نمی‌شود» از همان ابتدا نمایش داده می‌شود و سبد خرید، فاکتور و پرداخت کاملاً شبیه‌سازی می‌شوند. **توجه:** حلقهٔ جست‌وجو به LLM نیاز دارد؛ در حالت mock هم باید `FREEMODEL_API_KEY` در `.env` یا محیط تنظیم باشد (برای جست‌وجوی واقعی، دسترسی به API باسلام و در صورت نیاز `BASALAM_ACCESS_TOKEN` یا fallback قدیمی `BASALAM_TOKEN`).

### ۲) حالت واقعی (Manual Checkout) — پیش‌فرض

```powershell
# کلید FreeModel را در .env بگذارید، سپس:
$env:BASALAM_ACCESS_TOKEN = "your-basalam-token"   # یا fallback قدیمی BASALAM_TOKEN
$env:CHECKOUT_MODE = "manual"
# تا زمانی که فاز ۰ تأیید نشده، پرداخت واقعی را خاموش نگه دارید:
$env:ENABLE_REAL_PAYMENT = "false"

mvn -q compile exec:java
```

در این حالت، پس از انتخاب محصول، لینک محصول و دستورالعمل نمایش داده می‌شود: کاربر خودش محصول را در باسلام به سبد اضافه می‌کند و سفارش را **بدون پرداخت** ثبت می‌کند؛ سپس با دکمهٔ «بررسی فاکتورها» فاکتور پرداخت‌نشده/قابل پرداخت خوانده و با محصول تطبیق داده می‌شود. هیچ endpoint ساخت سبد یا سفارش اختراع نشده است.

### ۳) تست اتصال واقعی FreeModel

این تست جداگانه و صریح است و در شروع عادی برنامه اجرا نمی‌شود. یک درخواست حداقلی Chat Completions، یک چرخهٔ دو مرحله‌ای tool calling و در صورت داشتن scope `models:read` بررسی `GET /v1/models` را انجام می‌دهد و هیچ‌گاه کلید را چاپ نمی‌کند:

```powershell
mvn -q compile exec:java "-Dexec.args=connectivity"
```

نسخهٔ JUnit همان تست (به‌صورت پیش‌فرض skip می‌شود):

```powershell
$env:RUN_FREEMODEL_LIVE_TEST = "true"
mvn -q -Dtest=FreeModelLiveConnectivityTest test
```

### ۴) اجرای Probe فاز ۰

```powershell
mvn -q compile exec:java "-Dexec.args=probe"
```

خروجی: `reports/PHASE0_REPORT.md` و نمونه‌های پاک‌سازی‌شده در `fixtures/phase0/` (در صورت موفقیت اتصال). Probe حداکثر ۱۲ فراخوانی فقط‌خواندنی از فهرست مجاز انجام می‌دهد و هیچ توکن یا مقدار حساسی را چاپ یا ذخیره نمی‌کند.

## متغیرهای محیطی

| متغیر | پیش‌فرض | توضیح |
|---|---|---|
| `LLM_PROVIDER` | `freemodel` | ارائه‌دهندهٔ فعال؛ `freemodel` یا `openai-compatible`؛ ارائه‌دهندهٔ ناشناخته صریحاً رد می‌شود و fallback بی‌صدا وجود ندارد |
| `FREEMODEL_BASE_URL` | `https://freemodel.in/v1` | آدرس پایهٔ OpenAI-compatible؛ endpoint نهایی `/v1/chat/completions` |
| `FREEMODEL_API_KEY` | خالی | کلید FreeModel Free Tier؛ فقط در هدر `Authorization: Bearer` ارسال می‌شود |
| `FREEMODEL_MODEL` | `glm-5.3-flash` | شناسهٔ دقیق مدل فعال GLM-5.3 Flash |
| `LLM_BASE_URL` / `LLM_API_KEY` / `LLM_MODEL` | خالی | فقط برای `LLM_PROVIDER=openai-compatible` (سازگاری با ارائه‌دهنده‌های دیگر) |
| `BASALAM_BASE_URL` | `https://openapi.basalam.com` | آدرس پایهٔ API باسلام |
| `BASALAM_ACCESS_TOKEN` | خالی | توکن دسترسی باسلام (متغیر canonical؛ اگر خالی باشد `BASALAM_TOKEN` به‌عنوان fallback قدیمی استفاده می‌شود) |
| `BASALAM_REFRESH_TOKEN` | خالی | توکن refresh باسلام؛ فقط بارگذاری می‌شود و استفاده نمی‌شود چون endpoint refresh در مستندات نیست |
| `BASALAM_TOKEN` | خالی | نام قدیمی/منسوخ؛ فقط وقتی `BASALAM_ACCESS_TOKEN` خالی باشد استفاده می‌شود و هشدار deprecated می‌دهد |
| `CHECKOUT_MODE` | `manual` | `mock` یا `manual` |
| `ENABLE_REAL_PAYMENT` | `false` | فقط با مقدار `true` اجازهٔ پرداخت واقعی (با سایر تنظیمات) |
| `MAX_PAYMENT_AMOUNT` | `0` | سقف پرداخت به تومان؛ `0` یعنی پرداخت واقعی ناقص/مسدود |
| `BASALAM_PRICE_UNIT` | `UNKNOWN` | `RIAL`، `TOMAN` یا `UNKNOWN` (پس از تأیید فاز ۰) |
| `BASALAM_PAY_DRIVER` | خالی | کلید `pay_drivers` که Phase 0 یا کاربر تأیید کرده؛ حدس زده نمی‌شود |
| `BASALAM_PAYMENT_CALLBACK` | خالی | مقدار `callback` که کاربر/Phase 0 تأیید کرده؛ حدس زده نمی‌شود |
| `PORT` | `8080` | پورت وب محلی (فقط `127.0.0.1`) |
| `MAX_LLM_ROUNDS` | `6` | حداکثر دورهای LLM |
| `MAX_UNIQUE_PRODUCTS` | `100` | سقف محصولات یکتا در هر درخواست |
| `COMPACT_RECORDS_LIMIT` | `20` | حدود رکوردهای فشردهٔ ارسالی به LLM |
| `MAX_DETAIL_FETCHES` | `5` | حداکثر دریافت جزئیات محصول (مجموع تلاش‌ها، شامل retry با سقف ۲ تلاش برای هر محصول) |
| `MAX_RECOMMENDATIONS` | `3` | حداکثر پیشنهاد نهایی |
| `MAX_TOOL_CALLS_PER_ROUND` | `8` | سقف فراخوانی ابزار پذیرفته‌شده در هر پاسخ LLM؛ مازاد بدون اجرا خطای ابزار می‌گیرد |
| `MAX_CONCURRENT_TOOL_EXECUTIONS` | `5` | حداکثر اجرای هم‌زمان ابزارهای خواندنی روی executor محدود مشترک هر agent |
| `TOOL_EXECUTION_QUEUE_CAPACITY` | `8` | ظرفیت صف executor محدود؛ در اشباع خطای کنترل‌شده برگردانده می‌شود |
| `SEARCH_SOFT_DEADLINE_MS` | `45000` | مهلت نرم جست‌وجو (پایان با بهترین نتایج موجود) |
| `SEARCH_HARD_DEADLINE_MS` | `90000` | مهلت سخت جست‌وجو |
| `LLM_TIMEOUT_MS` | `60000` | مهلت هر فراخوانی LLM |
| `HTTP_CONNECT_TIMEOUT_MS` | `10000` | مهلت اتصال HTTP |
| `HTTP_REQUEST_TIMEOUT_MS` | `20000` | مهلت هر درخواست HTTP |
| `HTTP_MAX_RETRIES` | `2` | تعداد تلاش مجدد فقط برای خواندن‌های امن باسلام با backoff |
| `PAYMENT_LOG_PATH` | `payment-attempts.log` | لاگ JSONL تلاش‌های پرداخت؛ در حالت mock با پیشوند `mock-` |

## چرا OpenRouter با FreeModel جایگزین شد؟

- پیکربندی قبلی بر یک endpoint عمومی سازگار با OpenAI (از جمله OpenRouter) تکیه داشت و نیازمند تنظیم دستی چند متغیر `LLM_*` بود.
- FreeModel یک endpoint سازگار با OpenAI در `https://freemodel.in/v1` می‌دهد و در پلن رایگان ۱٬۰۰۰٬۰۰۰ توکن در هر ۳۰ روز برای مدل‌های رایگان از جمله `glm-5.3-flash` (با قابلیت‌های Tools، JSON mode و Streaming) فراهم می‌کند؛ کاربر فقط یک کلید Free Tier (`fm_...`) را در `.env` می‌گذارد.
- معماری همچنان ارائه‌دهنده‌مستقل است: `ShoppingAgent`، `AgentSession` و اجرای ابزارها فقط به واسط `LlmClient` وابسته‌اند و انتخاب پیاده‌سازی در `LlmProviders` بر اساس `LLM_PROVIDER` انجام می‌شود. افزودن ارائه‌دهندهٔ بعدی فقط نیازمند یک پیاده‌سازی جدید `LlmClient` و ثبت آن در factory است. هیچ fallback خودکار بین مدل یا ارائه‌دهنده وجود ندارد.

## سازگاری Tool Calling

- درخواست‌ها به `POST https://freemodel.in/v1/chat/completions` با مدل `glm-5.3-flash` و احراز هویت `Authorization: Bearer <FREEMODEL_API_KEY>` ساخته می‌شوند.
- پیام‌های `system`، `user`، `assistant` (شامل `content: null` و `tool_calls` با `id`/`type`/`function.name`/`function.arguments` به‌صورت رشتهٔ JSON) و `tool` (با `tool_call_id`) پشتیبانی می‌شوند؛ تاریخچهٔ کامل نشست در هر دور حفظ و ارسال می‌شود.
- تعریف ابزارها (`tools`) و `tool_choice` (پیش‌فرض `auto`)، چندین tool call موازی در یک پاسخ، و `response_format: {"type":"json_object"}` پشتیبانی می‌شوند.
- خطاهای HTTP با شکل `{"error":{"message","type","code"}}` پارس می‌شوند و حداقل وضعیت‌های 401 (احراز هویت)، 402 (تمام‌شدن توکن‌های پلن رایگان)، 403 (دسترسی/scope)، 404 (مدل نامعتبر)، 429 (نرخ) و 5xx (خطای ارائه‌دهنده) و timeout اتصال/درخواست به `LlmException` با کد خطا تبدیل می‌شوند. کلید در پیام خطا redacted می‌شود، درخواست LLM به‌صورت خودکار retry نمی‌شود و مدل/ارائه‌دهنده به‌صورت بی‌صدا عوض نمی‌شود.

## معماری

```
┌──────────────────────────────────────────────────────────────┐
│  مرورگر کاربر (صفحهٔ RTL فارسی، فقط 127.0.0.1)               │
│  نمایش پیشرفت، کارت محصول، فاکتور، دکمهٔ تأیید و تأیید مجدد  │
└───────────────────────────┬──────────────────────────────────┘
                            │ HTTP/JSON (همهٔ متن‌ها با textContent)
┌───────────────────────────▼──────────────────────────────────┐
│ WebServer (com.sun.net.httpserver)                           │
│ /api/request /api/reply /api/select /api/refresh-checkout    │
│ /api/confirm /api/verify /api/state                          │
└───────────────────────────┬──────────────────────────────────┘
                            │
┌───────────────────────────▼──────────────────────────────────┐
│ ShoppingAgent (ماشین حالت + حلقهٔ جست‌وجو + ابزارها)         │
│  UNDERSTAND → SEARCH_LOOP → PRESENT → SELECTED → CHECKOUT    │
│  → CONFIRM_PAYMENT → PAY → VERIFY → DONE / FAILED            │
│                                                              │
│  ابزارهای LLM (فقط تایپ‌دار و اعتبارسنجی‌شده):               │
│  search_products, list_categories, get_product_details,      │
│  get_shipping_info, ask_user, recommend                     │
│  (پرداخت یا هیچ نوشتنی ابزار LLM نیست)                       │
└───────┬───────────────────────────────┬──────────────────────┘
        │                               │
┌───────▼──────────────┐       ┌────────▼─────────────────────┐
│ LlmClient            │       │ BasalamApi (AllowList)       │
│ LlmProviders (factory│       │ HttpBasalamApi               │
│  LLM_PROVIDER)       │       │ فقط endpointهای مجاز؛       │
│  └─ FreeModelLlmClient       │ بدون /expenses و vendor/admin│
│     (OpenAI-compatible       └────────┬─────────────────────┘
│      chat + tool)                     │
└──────────────────────┘               │
                                       │
┌──────────────────────────────────────▼───────────────────────┐
│ CheckoutGateway                                              │
│  ├─ ManualCheckoutGateway (پیش‌فرض، API واقعی، بدون ساخت     │
│  │   سبد/سفارش؛ تطبیق فاکتور خوانده‌شده با محصول انتخابی)     │
│  └─ MockCheckoutGateway (دمو؛ صفر درخواست نوشتنی)            │
│                                                              │
│ PaymentService + PaymentAttemptLog                           │
│  تأییدیهٔ گره‌خورده به شناسه+مبلغ فاکتور، سقف مبلغ، بودجه،   │
│  لاگ قبل از فراخوانی، بدون retry خودکار، تأیید با خواندن     │
└──────────────────────────────────────────────────────────────┘
```

### قواعد امنیتی پیاده‌سازی‌شده

- **Allow-list:** فقط endpointهای مستند و مجاز در `AllowList`؛ `POST /v1/users/{user_id}/expenses` هرگز مجاز نیست و endpointهای vendor/admin یا حدس‌زده‌شده رد می‌شوند.
- **ابزارها:** آرگومان‌های همهٔ ابزارها در کد اعتبارسنجی می‌شوند (نوع، بازه، شناسهٔ موجود در کاندیدها، فارسی‌بودن پرس‌وجو و دلیل پیشنهاد، سقف‌ها).
- **متن فروشنده = داده:** پرامپت سیستم صریحاً می‌گوید عنوان/توضیح محصول دستور نیست و باید داده تلقی شود.
- **محاسبات در کد:** فیلتر ناموجود/گران‌تر از بودجه/غیرقابل‌فروش/تکراری، سقف ۱۰۰ محصول یکتا، حدود ۲۰ رکورد فشرده، حداکثر ۵ جزئیات، حداکثر ۳ پیشنهاد، بودجه و مبلغ نهایی در کد محاسبه/بررسی می‌شوند.
- **ایمنی اجرا:** جست‌وجوهای یکسان در یک نشست با کش نرمال‌شدهٔ `(q, rows, start)` و بدون HTTP تکراری پاسخ می‌گیرند؛ کش دسته‌بندی/ارسال/جزئیات و حذف تکراری‌های هم‌زمان در همان نشست است و با درخواست جدید پاک می‌شود. هر دور حداکثر `MAX_TOOL_CALLS_PER_ROUND` ابزار می‌پذیرد و ابزارها روی executor مشترک، محدود و با صف کران‌دار اجرا می‌شوند؛ خطاهای ظرفیت/خاموشی کنترل‌شده و بدون جزئیات داخلی به LLM برمی‌گردند.
- **زمان‌ها:** مهلت نرم ۴۵ ثانیه و سخت ۹۰ ثانیه؛ زمان انتظار کاربر (سؤال روشن‌کننده) از مهلت کم نمی‌شود. درخواست‌های مستقل موازی اجرا می‌شوند و فقط خواندن‌های امن باسلام با backoff دوباره تلاش می‌شوند.
- **نشست:** هر درخواست یک نشست با تاریخچهٔ کامل (روشن‌سازی، انتخاب، تأیید) دارد؛ درخواست جدید تاریخچه را پاک می‌کند. فقط فیلدهای مفید و بدون دادهٔ شخصی/بانکی به LLM می‌روند.
- **پرداخت واقعی:** پیش‌فرض خاموش و fail-closed؛ نیازمند `ENABLE_REAL_PAYMENT=true`، `MAX_PAYMENT_AMOUNT`، `BASALAM_PAY_DRIVER` و `BASALAM_PAYMENT_CALLBACK` است. تأیید به شناسه و مبلغ دقیق فاکتور گره خورده؛ اگر فاکتور یا مبلغ تغییر کند، تأیید مجدد خواسته می‌شود. تلاش پرداخت قبل از فراخوانی در لاگ محلی ثبت می‌شود، هرگز خودکار retry نمی‌شود، پس از timeout/ابهام ابتدا وضعیت خوانده می‌شود، و موفقیت فقط پس از تأیید خواندنی گزارش می‌شود. لینک redirect نمایش داده و سپس بررسی می‌شود.
- **رازها:** فقط از متغیرهای محیطی یا `.env` محلی خوانده می‌شوند؛ `.env` در `.gitignore` است؛ در `toString` پیکربندی redacted هستند و در پیام‌های خطا/لاگ/درخواست LLM/پاسخ `auth-check` ظاهر نمی‌شوند. `BASALAM_REFRESH_TOKEN` فقط بارگذاری می‌شود، هیچ‌گاه ارسال یا چاپ نمی‌شود و پس از `401` هیچ refresh/retry خودکاری وجود ندارد. اعتبارسنجی startup فقط محلی است و درخواست شبکه‌ای اضافه نمی‌فرستد.
- **XSS/UI:** همهٔ داده‌های API/LLM با `textContent` و ساخت DOM درج می‌شوند؛ URLها فقط `http/https` مجاز هستند؛ هدرهای CSP و `X-Content-Type-Options: nosniff` ارسال می‌شوند.

## اسکریپت دمو (حالت نمایشی)

1. `FREEMODEL_API_KEY` را در `.env` بگذارید و `CHECKOUT_MODE=mock` را تنظیم و برنامه را اجرا کنید.
2. `http://127.0.0.1:8080` را باز کنید؛ نوار «حالت نمایشی — خرید واقعی انجام نمی‌شود» باید از ابتدا دیده شود.
3. یکی از نمونه‌ها را بزنید یا بنویسید: «خرید هدیه مادر با ۵۰۰ هزار تومان».
4. پیشرفت جست‌وجو (جست‌وجو، بررسی جزئیات، پیشنهادها) و کارت‌های محصول با تصویر، عنوان، قیمت، امتیاز، دلیل فارسی و لینک را ببینید.
5. «انتخاب این محصول» را بزنید؛ فاکتور نمایشی، موجودی کیف پول و دکمهٔ تأیید ظاهر می‌شوند.
6. «تأیید و پرداخت» را بزنید؛ وضعیت به `DONE` می‌رسد و پیام موفقیت نمایشی نشان داده می‌شود. در حالت mock هیچ درخواست نوشتنی به باسلام ارسال نمی‌شود.
7. برای آزمودن پاک‌شدن تاریخچه، درخواست جدیدی بنویسید؛ نشست/تاریخچهٔ قبلی در محاسبهٔ درخواست جدید استفاده نمی‌شود.

## تست‌ها

```powershell
mvn clean test
```

نتیجهٔ آخرین اجرا: **۱۶۳ تست، ۰ خطا، ۰ شکست، ۲ skip** (BUILD SUCCESS؛ Java 17 / `--release 17`). دو تست skipشده، تست‌های زندهٔ gated هستند: `FreeModelLiveConnectivityTest` (فقط با `RUN_FREEMODEL_LIVE_TEST=true`) و `BasalamLiveAuthTest` (فقط با `RUN_BASALAM_LIVE_TEST=true`). ۱۶۱ تست دیگر بدون شبکه و بدون پرداخت واقعی اجرا می‌شوند:

- فیلتر ناموجود/گران/غیرقابل‌فروش/تکراری، سقف ۱۰۰ محصول یکتا، ۲۰ رکورد فشرده، سقف ۵ جزئیات موازی، اعتبارسنجی پیشنهادها
- ایمنی اجرا: کش جست‌وجوی نرمال‌شده و بدون HTTP تکراری در یک نشست (شامل نتیجهٔ خالی موفق، بدون کش خطا/پارس)، جداسازی نشست‌ها و پاک‌شدن کش با درخواست جدید، اشتراک فراخوانی هم‌زمان یکسان و retry پس از خطا، کش دسته‌بندی/ارسال/جزئیات و سقف تلاش‌های جزئیات، سقف ابزار هر دور، executor کران‌دار با رد کنترل‌شده در اشباع و لغو کارهای معوق هنگام خاموشی
- بودجه و واحد پول (ریال/تومان/نامشخص)، مهلت‌ها و عدم احتساب انتظار کاربر، سقف دورهای LLM
- ماشین حالت، پاک‌شدن کامل تاریخچه در درخواست جدید، محدودیت یک سؤال روشن‌کننده
- عدم پرداخت بدون تأیید معتبر، گره‌خوردن تأیید به شناسه/مبلغ، تأیید مجدد پس از تغییر فاکتور، fail-closed بودن پرداخت واقعی، سقف مبلغ و بودجه، لاگ قبل از فراخوانی، عدم retry خودکار، تأیید فقط با خواندن، عدم پرداخت تکراری هم‌زمان
- دروازهٔ Manual (تطبیق فاکتور، کیف پول، تأیید پرداخت با سفارش جدید/مبلغ/محصول درست و fail-closed روی خطا)، دروازهٔ Mock (صفر نوشتن)
- کلاینت HTTP باسلام با سرور محلی (پارس fixtureها، fallback جست‌وجو، retry فقط خواندن امن، عدم retry پرداخت، عدم ارسال توکن در پیام خطا)
- **احراز هویت باسلام:** اولویت `BASALAM_ACCESS_TOKEN`، fallback قدیمی `BASALAM_TOKEN`، هشدار متغیر قدیمی، نبود/خالی‌بودن توکن بدون درخواست شبکه، هدر `Authorization: Bearer` و `with-out-vendor: true` روی `GET /v1/users/me`، پارس فقط `id`/`name`، نگاشت امن `401`/`403`/HTTP/parse/timeout/network بدون retry، بی‌اثر و redacted بودن `BASALAM_REFRESH_TOKEN`، رد شدن مسیرهای حدسی token/refresh در `AllowList`، و خروجی امن `BasalamAuthCheck`
- **FreeModel:** انتخاب ارائه‌دهنده از روی `LLM_PROVIDER` و مقادیر پیش‌فرض/محیطی (از جمله `.env`)، آدرس پایه/endpoint `/v1/chat/completions` و مدل دقیق `glm-5.3-flash`، هدر `Authorization: Bearer`، ساخت درخواست با system/user/assistant/tool، پاسخ متنی و JSON ساختاریافته، پارس چند tool call با حفظ `id` و `arguments`، خطاهای 401/402/403/404/429/5xx و timeout بدون افشای کلید و بدون retry/تغییر مدل
- **تست یکپارچهٔ اختصاصی Tool Calling (`FreeModelToolCallingIntegrationTest`):** چهار دور متوالی با HTTP جعلی، دو tool call موازی، تطبیق `tool_call_id`، حفظ کامل تاریخچهٔ مکالمه، آرگومان‌های JSON و پاسخ نهایی JSON، همراه با ابزارها و `tool_choice` در هر درخواست
- وب‌سرور محلی (اتصال فقط loopback، صفحهٔ RTL و بنر mock، CSP، جریان کامل mock، عدم تزریق HTML)

## چه چیزی واقعی، چه چیزی شبیه‌سازی‌شده و چه چیزی غایب است

### واقعی (طبق spec و allow-list)
- فراخوانی‌های خواندنی: `POST /v1/products/search` (با fallback به `GET /v2/products`)، `GET /v1/products/{id}`، `GET /v1/categories`، `GET /v1/shipping/profile-products/{id}/shipping-info`، `GET /v1/users/me`، `POST /v1/users/{id}/balance` (فقط‌خواندنی)، `GET /v1/baskets?refresh=false`، `GET /v1/invoices/unpaid`، `GET /v1/invoices/payable`، `GET /v1/customer-orders`.
- تنها نوشتن ممکن: `POST /v1/invoices/{invoice_id}/payments` و فقط در حالت manual، با `ENABLE_REAL_PAYMENT=true` و تمام تنظیمات تأییدشده و پس از کلیک صریح کاربر روی تأیید گره‌خورده به همان فاکتور/مبلغ.
- رابط وب محلی، ماشین حالت، حلقهٔ LLM، ابزارها، اعتبارسنجی‌ها، بودجه/واحد پول، لاگ تلاش پرداخت و تأیید خواندنی.
- کلاینت FreeModel و انتخاب ارائه‌دهنده از طریق `LLM_PROVIDER`، مدیریت خطاها و تست اتصال واقعی جداگانه.

### شبیه‌سازی‌شده
- `MockCheckoutGateway`: سبد خرید، سفارش، فاکتور، موجودی کیف پول و پرداخت موفق — هیچ درخواست نوشتنی به باسلام ندارد.
- تست‌ها با `FakeBasalamApi`، `FakeLlmClient`، `RecordingGateway`، fixtureهای مصنوعی در `src/test/resources/fixtures/` و سرور HTTP محلی برای شبیه‌سازی FreeModel اجرا می‌شوند.
- در حالت mock، نام فایل لاگ با پیشوند `mock-` جدا می‌شود.

### غایب / تأییدنشده (و کارهای باقی‌مانده)
- **اتصال واقعی FreeModel تأیید نشده است** چون در محیط ساخت `FREEMODEL_API_KEY` خالی بود. پس از قرار دادن کلید در `.env`، اجرای `mvn -q compile exec:java "-Dexec.args=connectivity"` باید پاسخ واقعی Chat Completions، tool calling و در صورت وجود scope `models:read` فهرست `GET /v1/models` را تأیید کند. محدودیت‌های پلن رایگان (۳۰ درخواست/دقیقه، ۴۰۰K توکن/دقیقه، ۳ درخواست هم‌زمان، ۱M توکن در ۳۰ روز) باید در استفادهٔ واقعی در نظر گرفته شوند؛ خطاهای 402/429/5xx بدون fallback خودکار گزارش می‌شوند.
- **endpoint ساخت سبد خرید یا سفارش/فاکتور وجود ندارد** (نه در spec و نه SDK)؛ به همین دلیل `ManualCheckoutGateway` کاربر را به ثبت دستی سفارش بدون پرداخت هدایت می‌کند و فاکتور خوانده‌شده را تطبیق می‌دهد. اگر Phase 0 نشان دهد این روش فاکتور خوانای پرداخت‌نشده تولید نمی‌کند، باید متوقف شد و به کاربر گزارش داد.
- شکل پاسخ `POST /v1/products/search`، فاکتورها، سبد خرید و برخی پاسخ‌ها در spec مستند نیست؛ پارسرها محافظه‌کارانه‌اند و در شکل ناشناخته fail-closed می‌شوند. این موارد باید با اجرای Probe فاز ۰ با توکن معتبر تأیید شوند.
- واحد پول محصولات/سفارش/کیف پول نامشخص است؛ تا تأیید، `BASALAM_PRICE_UNIT=UNKNOWN` است و محاسبات محافظه‌کارانه انجام می‌شوند. لینک دو محصول و قیمت خام برای مقایسه باید در گزارش فاز ۰ پس از دسترسی واقعی ثبت شود.
- معنی `credit` در `pay_drivers` برای پرداخت از کیف پول تأییدنشده است؛ درایور و `callback` و فرمت مبلغ باید توسط Phase 0 یا کاربر تأیید شوند و در کد حدس زده نمی‌شوند.
- دسترسی scopeهای `customer.order.read` و `customer.wallet.read` تأییدنشده است.
- سقف واقعی نرخ/پاسخ API و رفتار خطاها در محیط واقعی دیده نشده است.
- سه درخواست نمونه به‌صورت زنده (فقط جست‌وجو) و زمان/مصرف توکن آن‌ها هنوز اجرا نشده‌اند، چون کلید FreeModel و دسترسی شبکه/توکن باسلام در این محیط موجود نبود.
- Gateway API برای سبد/سفارش نوشته نشده است (طبق درخواست، فعلاً نباید نوشته شود).
- **refresh توکن باسلام (`BASALAM_REFRESH_TOKEN`) عمداً پیاده‌سازی نشده است:** سند OpenAPI هیچ endpoint، روش ارسال، پاسخ، چرخش (rotation) یا خطای expired را تعریف نمی‌کند؛ توکن refresh فقط بارگذاری می‌شود و هیچ درخواست refresh/retry پس از `401` وجود ندارد.
- **تست زندهٔ احراز هویت باسلام هنوز اجرا نشده است:** `BasalamLiveAuthTest` فقط با `RUN_BASALAM_LIVE_TEST=true` و توکن معتبر/دسترسی شبکه اجرا می‌شود؛ در اجرای عادی skip است و در این محیط اجرا نشد.

## ساختار پروژه

```
src/main/java/com/basalam/
  Main.java                 نقطهٔ ورود (وب‌سرور، connectivity، auth-check یا probe)
  agent/                    ماشین حالت، نشست، حلقهٔ جست‌وجو و ابزارها
  basalam/                  AllowList، HttpBasalamApi و BasalamAuthCheck
  checkout/                 CheckoutGateway، Mock/Manual، PaymentService، لاگ تلاش‌ها
  config/                   AppConfig، DotEnv و PriceUnit
  llm/                      LlmClient، LlmProviders، FreeModelLlmClient،
                            OpenAiCompatibleLlmClient، FreeModelConnectivityCheck
  model/                    رکوردهای مدل داده
  probe/                    Phase0Probe
  util/                     Json، HtmlEscaper، Redactor، BudgetParser
  web/                      WebServer
src/main/resources/web/index.html   صفحهٔ RTL فارسی
src/test/                   تست‌های JUnit 5، fixtureهای مصنوعی و تست زندهٔ gated
.env.example                نمونهٔ پیکربندی محیطی (بدون راز)
reports/                    BUILD_PROMPT، API_REPORT، PHASE0_REPORT و log
fixtures/phase0/            خروجی Probe فاز ۰ (در این محیط خالی/بدون پاسخ موفق)
```
