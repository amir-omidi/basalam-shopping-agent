# گزارش M9.8 — رد کلیدهای تکراری JSON در آرگومان‌های Tool Call

| | |
|---|---|
| **تاریخ** | 2026-12-30 |
| **هدف** | سخت‌سازی reliability برای رد کلیدهای تکراری JSON در آرگومان‌های LLM tool call، پیش از اجرای ابزار |
| **مبنا** | تغییرات uncommitted M9.7 روی `main` در HEAD `5dd3f0d`؛ همهٔ آثار M9.6 و M9.7 دست‌نخورده باقی ماندند |
| **دامنه** | حداقلی و متمرکز: فعال‌سازی strict duplicate detection در مسیر موجود Jackson، تست‌های offline و مستندات؛ بدون ابزار/آرگومان/Prompt/رتبه‌بندی/صفحه‌بندی/انتخاب محصول جدید |
| **محدودیت اجرا** | هیچ فراخوانی live به LLM یا Basalam API انجام نشد؛ `.env` یا secret بازبینی/چاپ نشد؛ چیزی stage، commit، reset، checkout، stash، revert، clean یا discard نشد |

---

## ۱. خطای مشاهده‌شده در M9.7

در اجرای واقعی read-only سناریوی اصلی M9.7 (اجرای اول، UTC `2026-12-30T14:43:29Z`)، LLM قصد داشت مجموعه‌ای متنوع از سه نوع محصول را با `recommend` ارائه کند: هدلایت `26081959`، چراغ‌قوهٔ دستی `42670625` و قطب‌نمای استیل `5314311`. اما provider به‌جای آرایه‌ای با سه شیء، یک شیء واحد با کلیدهای تکراری `product_id`/`reason` تولید کرد. نتیجهٔ مشاهده‌شده این بود که فقط آخرین محصول (`5314311`) در `recommend` پذیرفته شد، ابزار `{"status":"presented","count":1}` برگرداند و مجموعهٔ قصدشده پیش از رسیدن به اعتبارسنجی ابزار به یک توصیه فروپاشید. این رفتار در `reports/M9_7_INTELLIGENT_RECOMMENDATION_QUALITY.md` ثبت شده است.

---

## ۲. ریشهٔ مشکل

- پارسر مشترک `com.basalam.util.Json.MAPPER` از Jackson `ObjectMapper` پیش‌فرض استفاده می‌کند که در حالت عادی duplicate key را مجاز می‌داند و با معنای **last-value-wins** آن را در درخت JSON ادغام می‌کند.
- مسیر تولیدی `AgentToolArguments.parseObject(String json)` آرگومان خام tool call را با `Json.MAPPER.getFactory().createParser(text)` و سپس `Json.MAPPER.readTree(parser)` به `JsonNode` تبدیل می‌کرد. در این مسیر `JsonParser.Feature.STRICT_DUPLICATE_DETECTION` فعال نبود.
- چون ادغام کلیدهای تکراری در مرحلهٔ ساخت درخت JSON رخ می‌دهد، `validateRecommend` فقط یک شیء/یک محصول را می‌دید و شانس تشخیص «ورودی بدشکل» از دست می‌رفت. به همین ترتیب، duplicate key در هر سطح تودرتو نیز می‌توانست بی‌صدا به مقدار آخر تبدیل شود.
- `AgentToolArguments.parseObject` از قبل خطاهای `IOException` پارس را به `IllegalArgumentException` با پیام کنترل‌شده تبدیل می‌کرد و `ShoppingAgent.prepareTool` آن را به یک `PreparedTool` خطادار بدون اجرای ابزار و با ثبت tool result متناظر نگاشت می‌کرد؛ بنابراین نقطهٔ حداقلی و درست برای این سخت‌سازی همان ساخت parser در `parseObject` بود.

---

## ۳. پیاده‌سازی دقیق

تغییر production فقط یک خط در `src/main/java/com/basalam/agent/AgentToolArguments.java` است:

```java
private static ObjectNode parseObject(String json) {
    String text = json == null || json.isBlank() ? "{}" : json;
    try (JsonParser parser = Json.MAPPER.getFactory().createParser(text)) {
        parser.enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
        JsonNode node = Json.MAPPER.readTree(parser);
        if (node == null || !node.isObject() || parser.nextToken() != null) {
            throw new IllegalArgumentException("Invalid JSON arguments; expected an object.");
        }
        return (ObjectNode) node;
    } catch (IOException e) {
        throw new IllegalArgumentException("Invalid JSON arguments; expected an object.");
    }
}
```

- **استفاده از زیرساخت موجود Jackson:** فقط `parser.enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)` قبل از `readTree` اضافه شد؛ import `JsonParser` و `IOException` و وابستگی‌ها از قبل در پروژه بودند و هیچ dependency جدیدی اضافه نشد.
- **همهٔ سطوح تودرتو:** strict duplicate detection روی همان parser استریم فعال می‌شود و در زمان پارس کل سند اعمال می‌گردد؛ بنابراین کلید تکراری در شیء ریشه، شیء تودرتو و شیء داخل آرایه (مانند آیتم‌های `products` در `recommend`) همگی پیش از ساخت کامل درخت JSON رد می‌شوند.
- **سازگاری با JSON معتبر:** مسیر پارس برای ورودی معتبر بدون کلید تکراری تغییری ندارد؛ کلیدهای هم‌نام در اشیاء خواهر (مثلاً `product_id`/`reason` در دو آیتم مجزای `products`) تکراری محسوب نمی‌شوند و پذیرفته می‌شوند.
- **حفظ رفتار malformed tool call:** خطای `JsonParseException` (زیرنوع `IOException`) در همان `catch` موجود به `IllegalArgumentException("Invalid JSON arguments; expected an object.")` تبدیل می‌شود؛ `prepareTool` آن را به خطای tool با همان پیام برمی‌گرداند، ابزار اجرا نمی‌شود و `executeToolCalls` هم assistant tool_call را با یک tool result متناظر می‌بندد. در نتیجه session state، ترتیب/تطابق history و invariants موجود حفظ می‌شوند و اجرای جزئی رخ نمی‌دهد.
- **بدون تغییر خارج از دامنه:** schema ابزارها، نام ابزارها، Promptهای M9.7، رتبه‌بندی، صفحه‌بندی، اعتبارسنجی دامنه‌ای موجود و انتخاب محصولات تغییری نکردند.

---

## ۴. تست‌های اضافه‌شده و نتایج

فایل جدید: `src/test/java/com/basalam/agent/M9_8DuplicateJsonKeyValidationTest.java` با ۴ تست deterministic offline. تست‌ها مسیر تولیدی `AgentToolArguments.validate` و `ShoppingAgent.startNewRequest` با `FakeLlmClient`/`FakeBasalamApi` را اجرا می‌کنند؛ هیچ LLM یا API واقعی فراخوانی نمی‌شود.

| تست | پوشش |
|---|---|
| `duplicateKeysInRootObjectAreRejected` | کلید تکراری در ریشه برای `search_products`، `get_product_details` و `recommend`؛ همه با پیام کنترل‌شدهٔ `Invalid JSON arguments; expected an object.` رد می‌شوند. |
| `duplicateKeysInNestedObjectAreRejected` | کلید تکراری در شیء تودرتوی غیرآرایه‌ای و در شیء داخل آرایهٔ `products` در `recommend`؛ هر دو رد می‌شوند. |
| `validJsonWithDistinctKeysPassesAcrossObjects` | JSON معتبر با کلیدهای متمایز در هر شیء و کلیدهای هم‌نام در دو آیتم مجزای `products` بدون خطا به `Recommend` تبدیل می‌شود. |
| `malformedDuplicateKeyArgumentsDoNotExecuteToolsAndKeepHistoryPaired` | یک batch شامل فراخوانی‌های malformed با کلید تکراری برای search/details/recommend (ریشه و آیتم) و یک فراخوانی معتبر `list_categories`؛ فقط `categories` اجرا می‌شود، هیچ search/detail/recommend اجرا نمی‌شود، tool resultها دقیقاً یک‌به‌یک و به ترتیب با assistant tool_callها paired هستند، تاریخچه و درخواست بعدی LLM دست‌نخورده و کامل‌اند و وضعیت به `PRESENT` می‌رسد. |

### اجرای تست‌های متمرکز

- `M9_8DuplicateJsonKeyValidationTest`: **Tests run: 4, Failures: 0, Errors: 0, Skipped: 0 — BUILD SUCCESS**
- مجموعهٔ تست‌های مرتبط (شامل تست‌های malformed envelope و tool-call موجود):
  `M9_8DuplicateJsonKeyValidationTest,AgentToolCatalogTest,AgentSearchTest,M8BackendReliabilityTest,ToolHistoryIntegrityTest,AgentLoopReliabilityTest,M9_7RecommendationSetQualityTest`
  نتیجه: **Tests run: 73, Failures: 0, Errors: 0, Skipped: 0 — BUILD SUCCESS**
  - `M8BackendReliabilityTest` (شامل `malformedToolCallIdsAndNamesFailSafelyWithoutExecution`): 5/5 pass
  - `ToolHistoryIntegrityTest`: 6/6 pass
  - `AgentSearchTest`: 23/23 pass
  - `AgentToolCatalogTest`: 10/10 pass
  - `AgentLoopReliabilityTest`: 19/19 pass
  - `M9_7RecommendationSetQualityTest`: 6/6 pass

### اجرای کامل Maven

دستور: `mvn clean test` با Maven 3.10.3 و JDK 17 روی Windows

- **Tests run: 328, Failures: 0, Errors: 0, Skipped: 2**
- **BUILD SUCCESS**
- دو skip همان تست‌های gated قبلی هستند: `BasalamLiveAuthTest` (1) و `FreeModelLiveConnectivityTest` (1).

---

## ۵. دامنه و محدودیت‌ها

- **دامنهٔ دقیق:** این تغییر فقط duplicate key در آرگومان‌های tool call مسیر `AgentToolArguments.parseObject` را رد می‌کند. سایر پارس‌های JSON پروژه (پاسخ‌های LLM در لایهٔ provider، پاسخ‌های Basalam API و فایل‌های داخلی) تغییر نکرده‌اند و سیاست duplicate key آن‌ها همان رفتار قبلی است.
- **پیام خطا عمومی است:** خطای duplicate key از طریق همان پیام موجود `Invalid JSON arguments; expected an object.` گزارش می‌شود تا جزئیات parser/provider افشا نشود و رفتار با malformed JSON موجود یکسان بماند؛ بنابراین کلاینت/LLM دلیل دقیق «کلید تکراری» را از متن خطا نمی‌بیند.
- **رفتار خطا در حلقه:** آرگومان malformed فقط همان tool call را رد می‌کند و به tool result خطادار در history تبدیل می‌شود؛ LLM در دور بعدی می‌تواند پاسخ/فراخوانی را اصلاح کند. اگر LLM پاسخ متنی نهایی بدهد یا دور/مهلت تمام شود، مسیرهای fallback موجود بدون تغییر عمل می‌کنند.
- **بدون شاهد live جدید:** طبق محدودیت این مرحله هیچ فراخوانی LLM/Basalam واقعی انجام نشد؛ اینتگریشن واقعی provider برای duplicate key در این مرحله آزموده نشده است، اما رفتار parser و orchestration با تست‌های تولیدی offline پوشش داده شد.
- **عدم تغییر کیفیت مجموعهٔ M9.7:** این milestone فقط reliability پارس ورودی را سخت‌تر می‌کند و تنوع/کیفیت مجموعهٔ پیشنهادها، سیاست grounding دلیل، fallback آگاه از تنوع یا رفتار پس از `PRESENT` را تغییر نمی‌دهد؛ محدودیت‌های ثبت‌شده در گزارش M9.7 همچنان پابرجا هستند.

**فایل‌های تغییرکرده/جدید M9.8:** `src/main/java/com/basalam/agent/AgentToolArguments.java` (یک خط production)، `src/test/java/com/basalam/agent/M9_8DuplicateJsonKeyValidationTest.java` (جدید)، `reports/M9_8_DUPLICATE_JSON_KEY_VALIDATION.md` (جدید) و ورودی فشرده در `reports/log.md`. آثار قبلی M9.6/M9.7 دست‌نخورده و همه تغییرات uncommitted/untracked باقی ماندند.
