# بررسی ریشه‌ای مشکل لینک مستقیم محصولات باسلام

## ۱. خلاصه مسئله

در گزارش `reports/M9_HUMAN_EVALUATION.md` لینک‌هایی مانند `https://basalam.com/p/1001`، `https://basalam.com/p/1002` و `https://basalam.com/p/2001` نمایش داده شده‌اند که در عمل HTTP 404 برمی‌گردانند. این موضوع برای کاربر نهایی یک نقص جدی است، چون محصول پیدا شده ولی لینک باز کردن صفحه محصول کار نمی‌کند.

نتیجه بررسی این است که دو مسئله جدا از هم وجود دارد:

1. **مسئلهٔ داده‌های آزمایشی M9 (علت مستقیم 404های مشاهده‌شده):** شناسه‌های `1001`، `1002`، `2001` و سایر شناسه‌های M9 ساختگی هستند و URLهای `https://basalam.com/p/<id>` به‌صورت دستی در fixtureهای تست `M9HumanEvaluationTest` قرار داده شده‌اند، نه توسط کد production ساخته یا از پاسخ واقعی API استخراج شده‌اند. `ProductUrl` فقط اعتبار نحوی URL را بررسی می‌کند و وجود واقعی محصول را بررسی نمی‌کند؛ بنابراین این URLها از فیلتر عبور کرده‌اند. محصولی با شناسه `1001` در باسلام وجود ندارد و هر دو مسیر `/p/1001` و `GET /v1/products/1001` پاسخ 404 می‌دهند.
2. **شکاف واقعی در مسیر production برای به‌دست‌آوردن URL معتبر:** در مسیر عادی فعلی، جست‌وجو از `POST /v1/products/search` استفاده می‌کند که در پاسخ عمومی مشاهده‌شده فیلد `url` ندارد، و جزئیات از `GET /v1/products/{product_id}` می‌آید که در schema و پاسخ واقعی‌اش نیز فیلد `url` ندارد. در مقابل، endpointهای فهرست محصولات `GET /v1/products` و `GET /v2/products` فیلد `url` را با URL کامل و canonical صفحه محصول برمی‌گردانند. کد فعلی در مسیر جست‌وجو/جزئیات این endpointها را بر اساس `ids` صدا نمی‌زند؛ بنابراین در جریان عادی production معمولاً URL معتبر در دسترس نخواهد بود و خروجی به‌جای لینک غلط، «لینک در دسترس نیست» خواهد بود.

شواهد read-only واقعی (تاریخ بررسی: 2026-12-30):

- `GET https://openapi.basalam.com/v1/products?ids=2353535` با وضعیت 200 مقدار `"url": "https://basalam.com/arde_asil/product/2353535"` را برگرداند.
- `GET https://openapi.basalam.com/v2/products?ids=2353535&ids=20884355` با وضعیت 200 برای دو محصول URLهای `https://basalam.com/arde_asil/product/2353535` و `https://basalam.com/baroosta_com/product/20884355` را برگرداند.
- صفحه واقعی `https://basalam.com/arde_asil/product/2353535` با وضعیت 200 باز شد و canonical آن همان URL بود؛ صفحه `https://basalam.com/baroosta_com/product/20884355` نیز 200 و canonical یکسان داشت.
- `https://basalam.com/p/2353535` با وضعیت 301 به `/arde_asil/product/2353535` هدایت شد؛ اما `https://basalam.com/p/1001`، `/p/1002` و `/p/2001` وضعیت 404 برگرداندند.
- `GET https://openapi.basalam.com/v1/products/1001` پاسخ 404 داد و `GET /v1/products/2353535` پاسخ 200 بدون هیچ فیلد `url` داشت.

بنابراین `/p/{id}` یک مسیر قدیمی/میان‌بر با ریدایرکت سرور برای محصولات موجود است، نه مسیر canonical و نه مسیر قابل اتکا برای شناسه‌های ساختگی. الگوی canonical مشاهده‌شده `https://basalam.com/{vendor_identifier}/product/{id}` است. هیچ اصلاحی در کد production در این مرحله انجام نشده است.

## ۲. مسیر فعلی لینک در پروژه

### ۲.۱. ورود و اعتبارسنجی اولیه

- `src/main/java/com/basalam/model/Product.java`
  - فیلد `productUrl` در خط 33 تعریف شده است.
  - در compact constructor خطوط 59 تا 64، مقدار `productUrl` با `ProductUrl.validateOrNull(productUrl)` اعتبارسنجی و در صورت نامعتبر بودن `null` می‌شود.
- `src/main/java/com/basalam/basalam/ProductUrl.java`
  - کلاس صراحتاً می‌گوید URL هرگز از product id، title یا slug حدس زده نمی‌شود (خطوط 9 تا 15).
  - `validateOrNull` در خطوط 61 تا 105 فقط این موارد را بررسی می‌کند: نبود کاراکتر کنترلی/فاصله، قابل parse بودن با `URI`، نبود userinfo و port، scheme برابر `http`/`https`، host برابر `basalam.com` یا `www.basalam.com`، و path غیرخالی و غیر `/`.
  - این تابع **هیچ بررسی‌ای دربارهٔ صحت route، وجود محصول یا قابل دسترس بودن صفحه انجام نمی‌دهد**. به همین دلیل `https://basalam.com/p/1001` از نظر نحوی معتبر تلقی می‌شود، هرچند محصول وجود ندارد.
  - `sanitizeUntrustedUrls` در خطوط 27 تا 46 فقط URLهای نامعتبر را در متن آزاد حذف/جایگزین می‌کند و خودش URL نمی‌سازد.

### ۲.۲. استخراج URL از پاسخ API

- `src/main/java/com/basalam/basalam/HttpBasalamApi.java`
  - `parseProduct` در خطوط 684 تا 782 تنها جایی است که URL محصول از پاسخ JSON خوانده می‌شود:
    - خط 756: `.productUrl(ProductUrl.validateOrNull(textOrNull(node, "url")))`
  - اگر پاسخ JSON فیلد `url` نداشته باشد یا مقدار آن نامعتبر باشد، `productUrl` برابر `null` می‌ماند. هیچ fallbackای برای ساختن URL از `id` وجود ندارد.
  - `parseProduct` فیلد `vendor.identifier` را نمی‌خواند (تنها `vendor.title`/`vendor.name` و `vendor.id` در خطوط 728 و 758 خوانده می‌شوند).
  - `searchProductsPage` در خطوط 79 تا 112 درخواست `POST /v1/products/search` می‌فرستد (خط 90). فقط اگر پاسخ خالی معتبر با اجازهٔ fallback باشد، `GET /v2/products` را با `listingQuery` صدا می‌زند (خطوط 108 تا 111).
  - `listingQuery` در خطوط 132 تا 137 فقط `product_title`، `per_page`، `sort` و در صورت وجود `cursor` می‌فرستد؛ پارامتر `ids` را نمی‌فرستد.
  - `listProductsByCursor` در خطوط 119 تا 130 همان `listingQuery` را برای `GET /v2/products` استفاده می‌کند.
  - `getProductDetails` در خطوط 177 تا 186 درخواست `GET /v1/products/{productId}` می‌فرستد (خط 179) و پاسخ را با `parseProduct(node, ProductSource.DETAIL)` در خط 181 parse می‌کند.
  - `copyWithId` در خطوط 958 تا 985 مقدار `productUrl` را در خط 966 حفظ می‌کند.
  - `AllowList.java` در خطوط 13 تا 27 فقط `POST /v1/products/search` (خط 14)، `GET /v2/products` (خط 15) و `GET /v1/products/{id}` (خط 16) را در میان endpointهای محصول مجاز می‌داند. `GET /v1/products` (فهرست غیر cursor) در allowlist فعلی نیست؛ `GET /v2/products` هست.

### ۲.۳. ادغام جست‌وجو و جزئیات

- `Product.mergeDetail` در `Product.java` خطوط 147 تا 196:
  - خط 167: `d.productUrl != null ? d.productUrl : productUrl`
  - یعنی اگر جزئیات URL داشته باشد جایگزین می‌شود و اگر `null` باشد URL کاندیدای جست‌وجو حفظ می‌شود؛ URL معتبر با `null` پاک نمی‌شود.
- `ShoppingAgent.applyDetailResult` در `src/main/java/com/basalam/agent/ShoppingAgent.java` خطوط 1603 تا 1625:
  - خط 1608 `existing.mergeDetail(detail)` را صدا می‌زند.
  - خطوط 1622 و 1623 نتیجهٔ merge را در `session.candidates` و `session.detailedProducts` قرار می‌دهد.

### ۲.۴. خروجی به LLM، پیشنهاد نهایی و `view`

- `ShoppingAgent.compactRecord` در خطوط 2258 تا 2282:
  - خط 2272: `m.put("url", ProductUrl.validateOrNull(p.productUrl()));`
- `detailRecord` در خطوط 2284 به بعد از `compactRecord` شروع می‌کند و همان `url` را حفظ می‌کند.
- دستور سیستمی در `ShoppingAgent.java` خط 1010 صراحتاً می‌گوید: «Never invent products, prices or links. Only mention a product link when it is returned in tool output as `url`; never construct or guess a Basalam URL.»
- `ShoppingAgent.buildRecommendationFinalMessage` در خطوط 1747 تا 1820:
  - خط 1768: `String url = ProductUrl.validateOrNull(p.productUrl());`
  - خطوط 1769 و 1770: اگر `url` null باشد «لینک مستقیم: در داده‌های فعلی در دسترس نیست» چاپ می‌شود؛ در غیر این صورت همان URL چاپ می‌شود.
- `ShoppingAgent.view` در خطوط 2757 تا 2942:
  - `recommendations[].productUrl` در خط 2833 با `ProductUrl.validateOrNull` قرار می‌گیرد.
  - `selectedProduct.productUrl` در خط 2892 با `ProductUrl.validateOrNull` قرار می‌گیرد.
  - `checkout.productLink` در خط 2899 با `ProductUrl.validateOrNull` قرار می‌گیرد.
- `src/main/resources/web/index.html`:
  - تابع `safeProductUrl` در خطوط 334 تا 348 فقط scheme، host برابر `basalam.com`/`www.basalam.com`، نبود username/password/port و نبود path خالی/`/` را بررسی می‌کند و در خط 345 مقدار `u.href` را برمی‌گرداند.
  - این تابع در خط 485 برای لینک پیشنهاد و در خط 544 برای لینک checkout استفاده می‌شود. هیچ تبدیلی به `/p/` انجام نمی‌دهد و URL معتبر را خراب نمی‌کند؛ فقط آن را برای `href` فیلتر/نرمال‌سازی می‌کند.

### ۲.۵. پاسخ به پرسش‌های مشخص

1. **URL محصول اولین بار کجا وارد برنامه می‌شود؟** در production فقط در `HttpBasalamApi.parseProduct` خط 756 از فیلد `url` پاسخ JSON. در تست‌ها می‌تواند مستقیماً با `Product.builder().productUrl(...)` وارد شود.
2. **آیا مستقیماً از پاسخ API استخراج می‌شود؟** بله، از `node.get("url")` و سپس `ProductUrl.validateOrNull`.
3. **آیا در جایی URL از product id ساخته می‌شود؟** خیر. در کد production هیچ مسیر ساخت URL از شناسه وجود ندارد؛ تنها `ProductUrl` و `ShoppingAgent` اعتبارسنجی/نمایش می‌دهند. جست‌وجوی `/p/` در کد main فقط در fixture/تست‌ها یا کامنت‌ها دیده می‌شود.
4. **آیا fallbackای برای ساخت URL وقتی API آن را نمی‌دهد وجود دارد؟** خیر. مقدار `null` حفظ می‌شود و پیام «لینک مستقیم: در داده‌های فعلی در دسترس نیست» نمایش داده می‌شود.
5. **آیا `ProductUrl`، سریال‌سازی پیشنهاد یا کد فرانت‌اند می‌تواند URL معتبر را خراب کند؟** خیر. این لایه‌ها فقط اعتبارسنجی/حفظ می‌کنند؛ فرانت‌اند `u.href` را برای URLهای مجاز برمی‌گرداند و path را به `/p/` یا مسیر دیگر تغییر نمی‌دهد.
6. **آیا `Product.mergeDetail()` URL درست را حفظ می‌کند؟** بله، خط 167 فقط زمانی URL جزئیات را جایگزین می‌کند که غیر null باشد؛ در غیر این صورت URL کاندیدای جست‌وجو حفظ می‌شود.
7. **آیا URL خالی/ناقص/نامعتبر API می‌تواند با URL غلط ساخته‌شده جایگزین شود؟** در کد production خیر؛ `validateOrNull` برای مقدار ناموجود/نامعتبر `null` می‌دهد و جایگزینی ساخته‌شده وجود ندارد. اما در fixtureهای تست می‌توان URL ساختگی مثل `/p/1001` تزریق کرد. همچنین اگر API URLی بدهد که از نظر نحوی معتبر ولی صفحه‌اش 404 باشد، `ProductUrl` آن را رد نمی‌کند.
8. **URLهای M9 از کد production آمده‌اند، fixture ساختگی‌اند یا گزارش‌ساز؟** از fixture ساختگی تست آمده‌اند. در `M9HumanEvaluationTest.java`:
   - `baseProduct` در خطوط 707 تا 723 پارامتر `url` را در خط 717 با `.productUrl(url)` تنظیم می‌کند.
   - سناریوی ۱ در خطوط 85 تا 105 برای محصولات `1001` و `1002` مقدار `https://basalam.com/p/1001` و `/p/1002` را دستی می‌دهد؛ سناریوی ۲ در خطوط 144 تا 159 برای `2001` و `2002` و سایر سناریوها نیز به همین شکل.
   - `FakeBasalamApi` در `src/test/java/com/basalam/support/FakeBasalamApi.java` خطوط 30 تا 33 اشیای `Product` آماده را در حافظه نگه می‌دارد و مستقیماً برمی‌گرداند؛ بنابراین M9 اصلاً `HttpBasalamApi.parseProduct` یا JSON پاسخ واقعی API را اجرا نمی‌کند.
   - گزارش‌ساز `renderCard` در `M9HumanEvaluationTest.java` خطوط 1033 تا 1044 مقدار `p.productUrl()` را در خط 1039 می‌خواند و در خط 1043 به‌صورت لینک Markdown چاپ می‌کند؛ هیچ بررسی دسترسی واقعی انجام نمی‌دهد.
   - تنها اعتبارسنجی انجام‌شده برای این URLها همان `ProductUrl.validateOrNull` هنگام ساخت `Product` است که فقط شکل URL را می‌پذیرد.

## ۳. بررسی مستندات OpenAPI

منبع بررسی‌شده خود فایل `reports/openai_document.json` است (حجم حدود ۹۷۹ کیلوبایت). مشخصات کلی:

- `openapi`: `3.1.0`
- `info.title`: `Basalam OpenAPI Gateway`، `info.version`: `1.0.0`
- `servers`: فقط `https://openapi.basalam.com` با توضیح `Production Gateway`
- تعداد `paths`: 122 و تعداد `components.schemas`: 403
- `security` سراسری: `None` (و برای هیچ operationای `security` جداگانه تعریف نشده است)؛ با این حال `components.securitySchemes` شامل `HTTPBearer`، `Authorization` و `APIKeyHeader` است و بعضی endpointها در عمل احراز هویت می‌خواهند (مثلاً `GET /v1/vendors/174675/products` بدون توکن 401 داد).
- در کل سند برای محصولات، فیلد `url` فقط در schemaهای `core_a74ad8_PublicProductListItemResponse` و `core_a74ad8_PrivateProductListItemResponse` به‌صورت `{"anyOf":[{"type":"string"},{"type":"null"}],"title":"Url"}` آمده و در هر دو schema در فهرست `required` است (یعنی کلید باید حاضر باشد ولی می‌تواند `null` باشد). هیچ description، example یا patternای برای معنای این `url` در سند نیست.
- در `ReadProductResponse` (پاسخ `GET /v1/products/{product_id}`) هیچ فیلد `url` یا `slug`/`permalink`/`canonical` برای محصول وجود ندارد.
- در `ProductEntityResponse` (یکی از حالت‌های union پاسخ فهرست) نیز `url` وجود ندارد.
- در `VendorProductResponse` (پاسخ مدیریتی `GET /v1/vendors/{vendor_id}/products`) نیز `url` وجود ندارد.
- در `PublicVendorResponse` و `PrivateVendorResponse` فیلد `identifier` وجود دارد ولی URL محصول ندارد.
- در کل سند هیچ endpointای با عنوان یا هدف «resolve product URL» یا «canonical product URL» وجود ندارد و هیچ فیلد `permalink`، `canonical_url` یا `share_url` برای محصول تعریف نشده است.
- تنها schema دیگر مرتبط با محصول که `url` دارد `story_bec670_ProductInRedis` در پاسخ‌های reels است. این بخش مربوط به reels/story است، نه جست‌وجوی محصول یا جزئیات محصول، و برای resolve کردن URL محصول در ابزارهای خرید فعلی مناسب نیست. سایر `url`های سند مانند `VideoResponse.url`، `StoryPhoto.url`، `Webhook.url` و `Upload.url` مربوط به مدیا/وب‌هوک/آپلود هستند و URL صفحه محصول نیستند؛ نباید با `url` محصول اشتباه شوند.

### جدول endpointهای بررسی‌شده

| Endpoint | Purpose | Authentication | Inputs | Output (فیلدهای مرتبط) | URL evidence | Limitations |
|---|---|---|---|---|---|---|
| `POST /v1/products/search` (`product_search_ai_engine_api_v2_0_product_search_post`) | جست‌وجوی محصول | در سند `security: None`؛ فراخوانی عمومی read-only با بدنه `q`/`rows`/`start` بدون هدر Authorization وضعیت 200 داد | بدنه `search_06a943_ProductSearchModel`: `q`، `rows`، `start`، `filters`، `spellCheck` | schema پاسخ در سند `{}` است (مستند نشده). پاسخ واقعی مشاهده‌شده: `products[]` با `id`، `name`، `vendor.identifier`، `vendor.id`، `price`، `rating`، ... | **خیر**؛ در نمونه واقعی محصولات `url` نداشتند | schema پاسخ نامستند است؛ در نمونه عمومی `url` وجود ندارد؛ `vendor.identifier` هست اما URL API نیست؛ برای URL باید جای دیگری resolve شود |
| `GET /v1/products` (`read_products_list_v3_products_get`) | فهرست محصولات | در سند `security: None`؛ فراخوانی عمومی با `ids` بدون توکن 200 داد. با `product_title` تنها بدون `vendor_ids` پاسخ 422 داد | query: `ids[]`، `vendor_ids[]`، `product_title`، `vendor_title`، `vendor_mobile`، `category_id`، `status`، `created_at`، `page`، `per_page`، `sort`; header `Prefer` پیش‌فرض `return=minimal` | union از `PublicProductListResponse` / `PrivateProductListResponse` / `ProductEntityListResponse`؛ دو مورد اول `data[]` از نوع `PublicProductListItemResponse`/`PrivateProductListItemResponse` با `url` از نوع string یا null (و در `required`) | **بله**؛ نمونه واقعی `GET /v1/products?ids=2353535` مقدار `https://basalam.com/arde_asil/product/2353535` را برگرداند | در allowlist فعلی نیست؛ برای جست‌وجوی عمومی با `product_title` نیاز به `vendor_ids` دارد (پیام 422: «برای جستجو با نام محصول، ارسال آیدی غرفه الزامیست.» و «بدون ورود به حساب کاربری، ارسال آیدی محصول یا آیدی غرفه الزامیست.»)؛ `url` می‌تواند null باشد؛ union حالت `ProductEntityResponse` فیلد `url` ندارد |
| `GET /v2/products` (`read_products_cursor_list_v4_products_get`) | فهرست محصولات به‌صورت cursor | در سند `security: None`؛ فراخوانی عمومی با `ids` بدون توکن 200 داد؛ `product_title` تنها بدون `vendor_ids` پاسخ 400 داد: `product_title requires vendor_ids` | query: همان پارامترهای `GET /v1/products` به‌علاوه `skus[]`، `cursor` (Product ID cursor)؛ header `Prefer` پیش‌فرض `return=minimal` | union از `PublicCursorProductListResponse` / `PrivateCursorProductListResponse` / `ProductEntityCursorListResponse`؛ دو مورد اول `data[]` از نوع `PublicProductListItemResponse`/`PrivateProductListItemResponse` با `url` (string/null و required) | **بله**؛ نمونه واقعی `GET /v2/products?ids=2353535&ids=20884355` و حالت comma-separated آن هر دو 200 و URLهای canonical دو محصول را برگرداندند | در allowlist هست و client فعلی آن را دارد، ولی `listingQuery` فعلی فقط `product_title` می‌فرستد نه `ids`؛ `url` می‌تواند null باشد؛ حالت `ProductEntityResponse` فیلد `url` ندارد؛ endpoint اختصاصی resolve نیست و باید با `ids` صدا زده شود |
| `GET /v1/products/{product_id}` (`read_product_v4_products__product_id__get`) | جزئیات محصول | در سند `security: None`؛ فراخوانی عمومی `GET /v1/products/2353535` بدون توکن 200 داد | path: `product_id` (integer، اجباری)؛ header `Prefer` اختیاری | `ReadProductResponse`: `id`، `title`، `price`، `vendor` (شامل `id`، `identifier`، ...)، `is_saleable`، `attributes`، `attribute_groups`، `variants`، `navigation` (slugهای دسته) و ...؛ **بدون `url`** | **خیر**؛ نه schema و نه پاسخ واقعی `url` محصول ندارند | تنها endpoint جزئیات فعلی است و URL نمی‌دهد؛ `vendor.identifier` دارد اما استخراج/ساخت URL از آن یک مرحلهٔ اضافه و ساخت URL است، نه فیلد مستقیم API |
| `GET /v1/vendors/{vendor_id}` (`read_vendor_v3_vendors__vendor_id__get`) | جزئیات غرفه/فروشنده | در سند `security: None`؛ فراخوانی عمومی `GET /v1/vendors/174675` بدون توکن 200 داد | path: `vendor_id` (integer)؛ header `Prefer` اختیاری | `PublicVendorResponse`/`PrivateVendorResponse`: `id`، `identifier`، `title`، ...؛ بدون URL محصول | **خیر**؛ URL محصول ندارد؛ فقط `identifier` (مثل `arde_asil`) را می‌دهد | نیاز به vendor_id دارد؛ endpoint جدا؛ در allowlist نیست؛ برای URL محصول باید با id محصول ترکیب شود که همان ساخت URL است |
| `GET /v1/vendors/{vendor_id}/products` (`read_vendor_products_v3_vendors__vendor_id__products_get`) | فهرست محصولات یک غرفه | نیاز به احراز هویت؛ فراخوانی بدون توکن برای vendor `174675` پاسخ 401 `invalid authorization header` داد | path: `vendor_id`؛ query شامل `title`، `category`، `statuses`، فیلترهای `stock/price/preparation_day`، `ids`، `page`، `per_page`، `sort` و ... | `VendorProductListResponse` با `data[]` از نوع `VendorProductResponse`؛ `VendorProductResponse` فیلد `url` ندارد | **خیر**؛ فیلد `url` در `VendorProductResponse` وجود ندارد | مدیریتی/غرفه‌دار و نیازمند auth؛ برای buyer agent فعلی و MVP مناسب نیست |

## ۴. بررسی ساختار لینک سایت باسلام

بررسی read-only در تاریخ 2026-12-30:

1. **لینک‌های صفحه اصلی:** HTML صفحهٔ `https://basalam.com/` لینک‌های واقعی محصول را به شکل `/{vendor_identifier}/product/{id}` دارد؛ نمونه‌های مشاهده‌شده: `/arde_asil/product/2353535`، `/zhinous_collection/product/68393921`، `/kalaahwazz/product/4831399`، `/dan-dan/product/7899480`.
2. **صفحه محصول واقعی:** 
   - `https://basalam.com/arde_asil/product/2353535` با وضعیت 200 باز شد؛ عنوان صفحه محصول ارده کنجد ممتاز بود و `<link rel="canonical">` و `og:url` آن `https://basalam.com/arde_asil/product/2353535` بود.
   - `https://basalam.com/baroosta_com/product/20884355` نیز با وضعیت 200 باز شد و canonical آن همان URL بود.
3. **ریدایرکت:** درخواست بدون دنبال کردن ریدایرکت به `https://basalam.com/p/2353535` پاسخ `301` با هدر `Location: /arde_asil/product/2353535` داد. درخواست به `https://www.basalam.com/arde_asil/product/2353535` هم در نهایت به `https://basalam.com/arde_asil/product/2353535` رسید.
4. **شناسه‌های ساختگی M9:** درخواست به `https://basalam.com/p/1001`، `https://basalam.com/p/1002` و `https://basalam.com/p/2001` همگی 404 برگرداندند؛ `GET https://openapi.basalam.com/v1/products/1001` نیز 404 داد و `GET /v1/products?ids=1001` نتیجهٔ خالی برگرداند. این شناسه‌ها محصول واقعی باسلام نیستند.
5. **دربارهٔ جست‌وجوی سایت:** صفحهٔ `/s?q=...` در HTML اولیهٔ سرور به‌صورت client-side رندر می‌شود و لینک محصول در HTML خام آن استخراج نشد؛ بنابراین «کلیک روی نتیجه جست‌وجو» مستقیماً در این بررسی ثبت نشده است. با این حال، پاسخ عمومی `POST /v1/products/search` برای محصول واقعی `20884355` فیلد `vendor.identifier = baroosta_com` را داشت و endpoint عمومی فهرست همان محصول URL کامل canonical `https://basalam.com/baroosta_com/product/20884355` را برگرداند؛ صفحهٔ همان URL نیز 200 و canonical یکسان داشت.
6. **تفاوت شناسه‌ها:** `id` محصول یک عدد داخلی است (مثلاً `2353535` یا `20884355`). مسیر canonical صفحه محصول فقط از عدد محصول ساخته نمی‌شود و شامل slug/identifier غرفه و کلمهٔ `product` است: `https://basalam.com/{vendor_identifier}/product/{id}`. شناسه عددی غرفه (مثلاً `vendor.id = 174675`) با `vendor.identifier` (مثلاً `arde_asil`) متفاوت است. مسیر `/p/{id}` فقط یک ریدایرکت قدیمی است که برای محصول موجود کار می‌کند و برای شناسه ناموجود 404 می‌دهد.

## ۵. علت ریشه‌ای مشکل

### علت مستقیم 404های گزارش M9: fixtureهای ساختگی

- شناسه‌های `1001`، `1002`، `2001` و ... در `M9HumanEvaluationTest` شناسه‌های ساختگی برای محصولات آزمایشی‌اند.
- URLهای `https://basalam.com/p/<id>` در خود تست به‌صورت دستی به `baseProduct(..., url, ...)` داده شده و در `baseProduct` خط 717 با `.productUrl(url)` روی `Product` قرار گرفته‌اند.
- `FakeBasalamApi` مستقیماً همان اشیای `Product` را به `ShoppingAgent` می‌دهد و مسیر HTTP/JSON واقعی `HttpBasalamApi.parseProduct` اجرا نمی‌شود؛ بنابراین این URLها نه از پاسخ JSON باسلام آمده‌اند و نه کد production آن‌ها را ساخته است.
- `ProductUrl.validateOrNull` فقط شکل URL را می‌پذیرد و `/p/1001` را به‌عنوان URL با host باسلام و path غیرخالی قبول می‌کند؛ در نتیجه گزارش M9 آن را به‌صورت لینک چاپ می‌کند.
- پس **URLهای `/p/1001`، `/p/1002` و `/p/2001` مصنوعات fixtureهای ساختگی M9 هستند و نمایندهٔ رفتار واقعی production نیستند.** هرچند گزارش M9 در متن خود عنوان می‌کند داده‌ها fixture هستند، این لینک‌ها در عمل قابل کلیک و 404 هستند و باید در گزارش/تست به‌صورت صریح با وضعیت «ساختگی/تأییدنشده» یا بدون لینک واقعی نمایش داده شوند.

### شکاف واقعی production: نبود URL در پاسخ‌های جست‌وجو و جزئیات فعلی

- در پاسخ عمومی و واقعی `POST /v1/products/search` که کد فعلی برای جست‌وجو استفاده می‌کند، فیلد `url` مشاهده نشد؛ schema پاسخ در OpenAPI نیز مستند نشده است.
- در پاسخ واقعی و schema مربوط به `GET /v1/products/{product_id}` (جزئیات محصول) نیز هیچ فیلد `url` وجود ندارد.
- `parseProduct` خط 756 فقط `node.get("url")` را می‌خواند و هیچ fallbackای ندارد.
- `searchProductsPage` فقط در صورت خالی بودن معتبر پاسخ جست‌وجو به `GET /v2/products` با `product_title` fallback می‌کند؛ `listingQuery` فعلی `ids` را نمی‌فرستد و `GET /v1/products` نیز اصلاً در allowlist نیست.
- نتیجه: در مسیر عادی production (جست‌وجو با `POST /v1/products/search` و سپس جزئیات با `GET /v1/products/{id}`)، `productUrl` معمولاً `null` می‌ماند. این behavior با سیاست «لینک ساختگی نساز» سازگار است و در خروجی «لینک در داده‌های فعلی در دسترس نیست» نمایش داده می‌شود، اما قابلیت لینک مستقیم محصول را از دست می‌دهد.
- هیچ شاهدی وجود ندارد که production فعلی URL `/p/1001` بسازد یا URL معتبر API را به `/p/` تبدیل کند؛ کد production فاقد هرگونه ساخت URL است.

### شکاف معنایی اعتبارسنجی

`ProductUrl` فقط URL را از نظر امنیت و شکل بررسی می‌کند. چهار وضعیت باید از هم جدا شوند:

1. **ناموجود/نامشخص (`missing`):** API هیچ URL معتبری نداده یا مقدار `null`/نامعتبر بوده است؛ باید بدون لینک نمایش داده شود.
2. **ساختگی/آزمایشی (`fixture_synthetic`):** URL فقط در fixture تست قرار داده شده و محصول/آدرس واقعی نیست؛ نباید به‌عنوان لینک قابل کلیک واقعی نمایش داده شود.
3. **از API گرفته‌شده (`api_provided`):** URL از فیلد `url` پاسخ مستند API (فهرست محصولات) آمده و از نظر نحوی معتبر است؛ هنوز وجود واقعی صفحه در لحظه اجرا بررسی نشده است.
4. **تأییدشده با دسترسی واقعی (`live_verified`):** در صورت نیاز، با یک درخواست read-only به صفحه محصول پاسخ 2xx/301 معتبر و canonical مطابق تأیید شده باشد. این وضعیت برای هر درخواست کاربر در MVP لازم نیست، اما باید در گزارش انسانی از «API-provided» جدا باشد.

## ۶. ابزارها و APIهای موجود برای حل مشکل

### پاسخ به پرسش‌های ابزارها

1. **آیا `search_products` می‌تواند URL قابل استفاده برگرداند؟** در وضعیت فعلی و بر اساس پاسخ واقعی `POST /v1/products/search`، خیر؛ چون پاسخ این endpoint فیلد `url` ندارد. اما می‌توان بدون تغییر تعریف ابزار، در `HttpBasalamApi` پس از parse کردن نتایج جست‌وجو، URLها را از `GET /v2/products?ids=...` بگیرد و در `Product` قرار دهد؛ در آن صورت `search_products` همان فیلد `url` را در compact record به LLM/UI برمی‌گرداند.
2. **آیا `get_product_details` می‌تواند URL قابل استفاده برگرداند؟** پاسخ فعلی `GET /v1/products/{id}` فیلد `url` ندارد، پس به‌تنهایی خیر. اما `HttpBasalamApi.getProductDetails` می‌تواند پس از دریافت detail، URL را با `GET /v2/products?ids={id}` resolve کند؛ همچنین اگر URL از مرحلهٔ جست‌وجو روی کاندیدا قرار گرفته باشد، `Product.mergeDetail` خط 167 آن را حفظ می‌کند.
3. **آیا operation مستند موجودی برای expose کردن وجود دارد؟** بله: `GET /v2/products` با پارامتر `ids` که `url` را در `PublicProductListItemResponse`/`PrivateProductListItemResponse` برمی‌گرداند. `GET /v1/products` نیز همین کار را می‌کند اما در allowlist فعلی نیست. هیچ endpoint اختصاصی «resolve product URL» وجود ندارد.
4. **آیا ابزار جدید Agent لازم است؟** خیر. `search_products` و `get_product_details` کافی‌اند و تغییر در `HttpBasalamApi` بدون تغییر تعریف toolها کافی است.
5. **آیا می‌توان مشکل را کاملاً در `HttpBasalamApi` حل کرد بدون تغییر tool definitions؟** بله؛ مسیر پیشنهادی همین است: افزودن enrichment/resolve URL در `HttpBasalamApi` با استفاده از `GET /v2/products?ids=...`. `ShoppingAgent` از قبل `url` را در `compactRecord`، `detailRecord`، پیام نهایی و `view` حفظ/نمایش می‌دهد.
6. **آیا افزودن tool جدید پیچیدگی غیرضروری LLM ایجاد می‌کند؟** بله؛ tool جدید یک مرحلهٔ orchestration اضافه می‌کند که ممکن است LLM آن را صدا نزند یا دیر صدا بزند. چون resolve URL یک جزئیات backend است، نباید به تصمیم LLM سپرده شود و ابزار جدید لازم نیست.

### مقایسهٔ ابزارها/APIهای موجود

| گزینه | Endpoint/ابزار | URL معتبر می‌دهد؟ | تغییر لازم | ارزیابی |
|---|---|---|---|---|
| ابزار جست‌وجو | `search_products` → `POST /v1/products/search` | در پاسخ واقعی فعلی خیر (`url` ندارد) | enrichment در `HttpBasalamApi` | tool کافی است، endpoint به‌تنهایی کافی نیست |
| ابزار جزئیات | `get_product_details` → `GET /v1/products/{id}` | خیر (`ReadProductResponse` `url` ندارد) | resolve/حفظ URL در `HttpBasalamApi`/merge | tool کافی است، endpoint به‌تنهایی کافی نیست |
| فهرست cursor موجود | `GET /v2/products` (با `listingQuery` فعلی) | فقط وقتی پاسخ `url` داشته باشد؛ `listingQuery` فعلی `product_title` می‌فرستد و بدون `vendor_ids` خطای 400 می‌دهد | افزودن query با `ids` و parse/استفاده از `url` | endpoint مستند، عمومی و از قبل allowlist شده؛ بهترین گزینه |
| فهرست صفحه‌ای | `GET /v1/products` با `ids` | بله (مشاهده شد) | افزودن به `AllowList` و client | کار می‌کند ولی allowlist جدید و کد بیشتری نسبت به گزینهٔ v2 لازم دارد |
| فروشنده | `GET /v1/vendors/{vendor_id}` | خیر؛ فقط `identifier` | افزودن endpoint/allowlist و ترکیب با id محصول | اضافه‌بار و نیازمند ساخت URL از identifier؛ توصیه نمی‌شود |
| reels | `/v1/reels/...` با `ProductInRedis.url` | برای محصولات reels ممکن است `url` داشته باشد | اتصال به pipeline بی‌ربط reels | برای خرید/جست‌وجوی محصول مناسب و قابل اتکا نیست |

## ۷. راهکارهای ممکن

### Option A — استخراج URL از پاسخ جست‌وجوی محصول (`POST /v1/products/search`)

- **پشتیبانی:** بر اساس schemaنامستند و پاسخ واقعی عمومی، این endpoint در حال حاضر فیلد `url` ندارد؛ فقط `id`، `name`، `vendor.identifier` و ... دارد.
- **تغییر لازم:** `parseProduct` از قبل `node.get("url")` را می‌خواند؛ اگر API در آینده یا در حالت auth فیلد `url` برگرداند، بدون تغییر parser قابل استفاده است. اما برای وضعیت فعلی کافی نیست.
- **مزایا:** صفر فراخوانی اضافه اگر API واقعاً `url` بدهد.
- **معایب:** در پاسخ مشاهده‌شده وجود ندارد؛ نمی‌توان روی آن حساب کرد.
- **قابلیت اتکا:** پایین برای وضعیت فعلی؛ وابسته به رفتار نامستند.
- **وابستگی/endpoint جدید:** ندارد.
- **تناسب MVP:** به‌عنوان مسیر اصلی کافی نیست؛ می‌توان آن را به‌عنوان سریع‌ترین مسیر در صورت وجود `url` نگه داشت.

### Option B — استخراج URL از پاسخ جزئیات (`GET /v1/products/{product_id}`)

- **پشتیبانی:** خیر؛ `ReadProductResponse` فیلد `url` ندارد و پاسخ واقعی `GET /v1/products/2353535` نیز فیلد `url` نداشت.
- **تغییر لازم:** غیرممکن بدون تغییر API یا ساخت URL از `vendor.identifier` + `id` که ساخت URL است و توصیه نمی‌شود.
- **مزایا:** هیچ فراخوانی اضافه‌ای لازم نیست (اگر API تغییر کند).
- **معایب:** در حال حاضر URL نمی‌دهد؛ اتکا به آن باعث می‌شود لینک‌ها همیشه غایب بمانند.
- **قابلیت اتکا:** صفر برای URL در وضعیت فعلی.
- **وابستگی/endpoint جدید:** ندارد.
- **تناسب MVP:** به‌تنهایی کافی نیست.

### Option C — استفاده از endpoint مستند دیگر (`GET /v2/products?ids=...` یا `GET /v1/products?ids=...`)

- **پشتیبانی:** بله؛ هر دو endpoint فیلد `url` را در `PublicProductListItemResponse`/`PrivateProductListItemResponse` دارند و در بررسی واقعی `GET /v2/products` با `ids` (هم تک‌تک و هم چندتایی) و `GET /v1/products?ids=2353535` URL کامل canonical برگرداندند.
- **تغییر لازم:** در `HttpBasalamApi` یک helper برای فراخوانی `GET /v2/products?ids=...` و استخراج `url` اضافه شود؛ مثلاً بعد از parse نتایج جست‌وجو یا به‌عنوان fallback در `getProductDetails` وقتی URL null است. `GET /v2/products` از قبل در `AllowList` خط 15 هست؛ فقط `listingQuery`/query builder باید حالت `ids` بگیرد. `GET /v1/products` نیاز به افزودن allowlist دارد و بنابراین گزینهٔ دوم است.
- **مزایا:** URL مستقیماً از فیلد مستند `url` می‌آید؛ canonical است؛ نیازی به ابزار جدید، کتابخانه جدید یا ساخت URL نیست؛ همان endpoint/fake/testهای موجود قابل استفاده‌اند؛ با `url: null` هم سازگار است.
- **معایب:** یک فراخوانی خواندنی اضافه در جریان جست‌وجو/جزئیات؛ باید خطا/تایم‌اوت آن optional باشد تا جست‌وجو را نشکند؛ باید `url` null و حالت‌های مختلف پاسخ union را مدیریت کرد.
- **قابلیت اتکا:** بالا (در حد مستندات و نمونه‌های واقعی)؛ با این حال وجود واقعی هر URL در لحظه هنوز باید به‌عنوان `api_provided` دیده شود و برای MVP می‌توان به همان URL API اعتماد کرد.
- **وابستگی/endpoint جدید:** endpoint جدیدی اضافه نمی‌شود؛ `GET /v2/products` از قبل در allowlist و client است. فقط query با `ids` اضافه می‌شود.
- **تناسب MVP:** **بله؛ بهترین گزینه.**

### Option D — استخراج URL از نتایج جست‌وجوی وب‌سایت

- **پشتیبانی:** فنی ممکن است اما بخش جست‌وجوی سایت client-side رندر می‌شود و در HTML اولیه لینک محصول استخراج نشد؛ نیازمند بررسی DOM/API داخلی سایت یا مرورگر headless است.
- **تغییر لازم:** یک integration خواندنی جدید با سایت/HTML/مرورگر وابسته به ساختار فرانت‌اند؛ خارج از `HttpBasalamApi` فعلی.
- **مزایا:** مستقل از API رسمی در صورت تغییر API.
- **معایب:** شکننده، وابسته به UI، هزینه بالا، نیاز به تست‌های جدید، احتمال تغییر layout، و اضافه شدن وابستگی/endpoint جدید.
- **قابلیت اتکا:** پایین‌تر از API رسمی؛ برای MVP مناسب نیست.
- **وابستگی/endpoint جدید:** بله (یکپارچه‌سازی جدید وب‌سایت یا مرورگر).
- **تناسب MVP:** **خیر.**

### Option E — استفاده از فیلد Canonical/Redirect

- **پشتیبانی:** فیلد `url` در `/v1/products` و `/v2/products` عملاً URL canonical کامل است (نمونه‌های واقعی با canonical صفحه محصول مطابقت داشتند). مسیر `/p/{id}` نیز برای محصول موجود 301 به canonical می‌دهد، اما برای شناسه ناموجود 404 می‌دهد و مسیر canonical نیست.
- **تغییر لازم:** استفاده از همان فیلد `url` پاسخ فهرست در Option C. استفاده از `/p/{id}` نیازمند حدس/ساخت مسیر و درخواست اضافه است و نباید به‌عنوان جایگزین اصلی استفاده شود.
- **مزایا:** `url` موجود در پاسخ API canonical و مستقیم است؛ ریدایرکت `/p/{id}` برای محصولات واقعی موجود کار می‌کند ولی ارزش افزوده‌ای ندارد.
- **معایب:** `/p/{id}` برای product id ناموجود یا حذف‌شده خطا می‌دهد؛ canonical واقعی شامل `vendor_identifier` است؛ اتکا به `/p/` یک قرارداد مستندنشده است.
- **قابلیت اتکا:** `url` API بالا؛ `/p/{id}` متوسط/پایین و غیرتوصیه‌شده برای ساخت.
- **وابستگی/endpoint جدید:** ندارد (Option C).
- **تناسب MVP:** **بله از طریق فیلد `url`؛ خیر برای ساخت `/p/{id}`.**

### Option F — برگرداندن نبود لینک وقتی URL تأییدشده وجود ندارد

- **پشتیبانی:** همین حالا در کد وجود دارد: `ProductUrl.validateOrNull` مقدار نامعتبر/خالی را `null` می‌کند و `buildRecommendationFinalMessage` خطوط 1768 تا 1770 می‌گوید «لینک مستقیم: در داده‌های فعلی در دسترس نیست»؛ فرانت‌اند نیز اگر URL نداشته باشد لینک نمی‌سازد.
- **تغییر لازم:** حفظ همین رفتار به‌عنوان fallback بعد از Option C؛ اگر resolve کردن URL با `/v2/products?ids=` شکست خورد یا `url` null بود، لینک نمایش داده نشود و جریان اصلی متوقف نشود.
- **مزایا:** امن، بدون URL ساختگی، بدون وابستگی، ساده؛ جلوی تکرار تجربهٔ 404 را می‌گیرد.
- **معایب:** کاربر لینک مستقیم ندارد (اما بهتر از لینک غلط است).
- **قابلیت اتکا:** بالا به‌عنوان fallback.
- **وابستگی/endpoint جدید:** ندارد.
- **تناسب MVP:** **بله، الزامی به‌عنوان fallback.**

### Option G (بررسی‌شده اما توصیه‌نشده) — ساخت URL از `vendor.identifier` + product id

- از نظر فنی `vendor.identifier` در `GET /v1/products/{id}` (مثلاً `arde_asil`) و در نتایج `POST /v1/products/search` وجود دارد و الگوی `/{identifier}/product/{id}` مشاهده شده است. اما این کار **ساخت URL** است، نه دریافت URL از API؛ به تغییرات آیندهٔ route/identifier حساس است و با اصل «لینک را از API بگیر، از شناسه نساز» تناقض دارد. تا زمانی که API فیلد `url` می‌دهد، دلیلی برای استفاده از آن نیست. اگر روزی API فیلد `url` را حذف کند، این گزینه نیازمند تصمیم و تأیید جداگانه و تست واقعی خواهد بود. برای MVP توصیه نمی‌شود.

## ۸. پیشنهاد نهایی برای MVP مسابقه

پیشنهاد نهایی، کوچک‌ترین راهکار قابل اتکا با حداقل تغییر است:

1. **استفاده از `GET /v2/products?ids=<id>` به‌عنوان resolver مبتنی بر API:** این endpoint از قبل در `AllowList` خط 15 مجاز است، در `HttpBasalamApi` وجود دارد و پاسخ آن در `PublicProductListItemResponse`/`PrivateProductListItemResponse` فیلد `url` را برمی‌گرداند. نیازی به endpoint جدید، کتابخانه جدید یا تغییر در `pom.xml` نیست.
2. **انجام resolve در `HttpBasalamApi` و نه در Agent/LLM:** پس از parse نتایج جست‌وجو (یا در صورت نبود URL در `getProductDetails`) شناسه‌های محدود و کاندیداها با `GET /v2/products?ids=...` پرسیده شوند و فقط مقدار `url` برگشتی از فیلد `url` API (با اعتبارسنجی `ProductUrl.validateOrNull`) در `Product` قرار گیرد. در صورت خطا/تایم‌اوت/`null` بودن `url`، مقدار `null` حفظ شود و جریان جست‌وجو/جزئیات با خطا متوقف نشود.
3. **حفظ سیاست عدم ساخت URL:** در production هیچ URLای از `/p/`، `/product/` یا `vendor.identifier` ساخته نشود؛ فقط `url` آمده از پاسخ API پذیرفته شود.
4. **استفاده از همان ابزارهای Agent:** `search_products`، `get_product_details` و `recommend` کافی‌اند؛ ابزار جدید اضافه نشود تا پیچیدگی orchestration و ریسک صدا نزدن ابزار توسط LLM زیاد نشود.
5. **مدیریت شفاف نبود URL:** اگر resolve ممکن نشد، در خروجی ابزار/پیام نهایی همان عبارت «لینک مستقیم: در داده‌های فعلی در دسترس نیست» نمایش داده شود و در گزارش‌های انسانی بین «URL از API»، «URL ساختگی fixture» و «URL تأییدشده با دسترسی واقعی» تفکیک قائل شویم.
6. **پاک‌سازی fixtureهای M9 در مرحلهٔ بعد (پس از تأیید):** URLهای ساختگی `/p/1001` و مانند آن نباید در گزارش انسانی به‌صورت لینک قابل کلیک بدون برچسب ساختگی نمایش داده شوند؛ بهتر است در تست‌های آفلاین یا URL `null` باشد یا fixture صریحاً `fixture` علامت‌گذاری شود و برای تست resolve، یک پاسخ fake از `GET /v2/products?ids=` با `url` ساختاریافته/آزمایشی (و نه IDهای واقعی جعلی) استفاده شود.

این راهکار کوچک‌ترین گزینه‌ای است که هم URL واقعی/مستند API را به کاربر می‌دهد، هم لینک ساختگی نمی‌سازد، هم بدون ابزار جدید یا وابستگی جدید قابل پیاده‌سازی است.

## ۹. مواردی که هنوز اثبات نشده‌اند

- **رفتار endpointهای نیازمند احراز هویت:** در این بررسی هیچ توکن یا `.env`ای استفاده نشد. رفتار `POST /v1/products/search` در حالت احراز هویت‌شده (مثلاً وجود `url` در پاسخ) اثبات نشده است؛ فقط پاسخ عمومی بدون Authorization مشاهده شد. schema پاسخ جست‌وجو در OpenAPI `{}` است.
- **رفتار production با توکن واقعی:** بدون اجرای live agent/LLM و بدون توکن نمی‌توان با قطعیت گفت production در عمل برای همهٔ محصولات لینک null می‌دهد یا در برخی حالت‌های auth/فهرست URL دارد؛ این نتیجه از کد و پاسخ‌های عمومی استنتاج شده است.
- **پوشش کامل `/v2/products?ids=`:** فقط دو نمونهٔ واقعی (`2353535` و `20884355`) و چند شناسهٔ ساختگی/تک‌تایی آزمایش شدند. رفتار برای batchهای بزرگ، محصولات حذف‌شده/خصوصی، محدودیت نرخ، `per_page`، فیلترهای دسترسی و حالت‌های `url=null` به‌صورت جامع تست نشده است.
- **ریدایرکت `/p/{id}`:** فقط برای یک محصول موجود (`2353535`) و سه شناسهٔ ساختگی (`1001`، `1002`، `2001`) مشاهده شد. رفتار این مسیر برای همهٔ انواع محصول (ناموجود، حذف‌شده، تنوع‌دار، غیرفعال) اثبات نشده است؛ با این حال canonical بودن آن از فیلد `url` API و canonical صفحه محصول تأیید نشد.
- **کلیک واقعی روی نتیجه جست‌وجوی سایت:** HTML سرور صفحهٔ `/s?q=...` به‌صورت client-side رندر می‌شود و در بررسی مستقیم لینک محصول از آن استخراج نشد؛ الگوی canonical از لینک‌های صفحه اصلی، پاسخ API و canonical صفحه محصول تأیید شد، نه از شبیه‌سازی کلیک مرورگر.
- **معنای دقیق فیلد `url` در همهٔ حالت‌ها:** در OpenAPI برای `url` توضیح/مثال/pattern وجود ندارد و فقط از رفتار واقعی دو محصول و پاسخ فهرست مشخص شد که canonical است؛ تضمین API برای همیشه بودن این ساختار وجود ندارد.
- **وضعیت M9 با fixtureهای واقعی‌تر:** M9 فعلی `HttpBasalamApi` را اجرا نمی‌کند و fixtureهایش Product آمادهٔ در حافظه‌اند؛ رفتار تست‌های M9 پس از تغییر به پاسخ JSON شبیه‌سازی‌شدهٔ API یا افزودن resolve واقعی بررسی نشده است.
- **احراز هویت/دسترسی endpointهای فروشنده:** `GET /v1/vendors/{id}/products` بدون توکن 401 داد؛ رفتار آن با توکن و کاربرد آن برای buyer بررسی نشد و برای MVP لازم نیست.
- **نبود URL در `GET /v1/products/2353535`:** این مورد در یک محصول واقعی مشاهده شد و schema نیز `url` ندارد؛ احتمال وجود فیلد غیرمستند در پاسخ‌های خاص یا نسخه‌های آیندهٔ API رد یا اثبات نشده است.

## ۱۰. فایل‌ها و بخش‌های احتمالی برای اصلاح

هیچ‌کدام از این تغییرات در این مرحله اعمال نشده‌اند؛ فقط فهرست نقاط احتمالی پس از تأیید رویکرد است:

- **`src/main/java/com/basalam/basalam/HttpBasalamApi.java`**
  - افزودن helper برای resolve کردن URL با `GET /v2/products?ids=...` (استفاده از `send` موجود و parse پاسخ فهرست با مدل `PublicProductListItemResponse`/`PrivateProductListItemResponse` یا حداقل parse امن `url`).
  - گسترش query builder / `listingQuery` یا افزودن متد جداگانه برای ارسال `ids` به `GET /v2/products` (فعلاً `listingQuery` خطوط 132 تا 137 فقط `product_title`/`cursor` دارد).
  - فراخوانی best-effort این helper در `searchProductsPage` (خطوط 79 تا 112) پس از parse نتایج غیرخالی و/یا در `getProductDetails` (خطوط 177 تا 186) وقتی `parsed.productUrl() == null` است.
  - حفظ `productUrl` در `copyWithId` خط 966 (از قبل درست است) و اطمینان از اینکه خطا/تایم‌اوت resolve باعث شکست جست‌وجو/جزئیات نمی‌شود.
  - نیازی به تغییر `AllowList.java` نیست اگر از `GET /v2/products` استفاده شود (خط 15 از قبل مجاز است)؛ در صورت انتخاب `GET /v1/products` باید rule آن (خطوط 13 تا 27) اضافه شود.
- **`src/main/java/com/basalam/model/Product.java` و `ProductUrl.java`**
  - برای حداقل راهکار، تغییر اجباری لازم نیستند: `mergeDetail` خط 167 URL کاندیدا را حفظ می‌کند و `ProductUrl` اعتبارسنجی نحوی/امنیتی را انجام می‌دهد.
  - اگر بخواهیم وضعیت منشأ/تأیید URL (`missing` / `api_provided` / `fixture` / `live_verified`) را در مدل نگه داریم، `Product` و serializerهای `ShoppingAgent` باید گسترش یابند؛ این کار برای MVP اجباری نیست و می‌تواند فاز بعدی باشد.
  - `ProductUrl` نباید route `/p/` یا `/product/` را hardcode کند؛ اگرچه می‌توان در آینده برای گزارش/اعتبارسنجی سخت‌گیرانه‌تر دربارهٔ ساختار URL تصمیم گرفت، اما اعتبارسنجی نحوی فعلی برای جلوگیری از URLهای مخرب کافی است و مسئولیت وجود واقعی صفحه را ندارد.
- **`src/main/java/com/basalam/agent/ShoppingAgent.java`**
  - برای حداقل راهکار تغییر production لازم نیست: `compactRecord` خط 2272، `detailRecord`، `mergeDetail` در `applyDetailResult` خط 1608، پیام نهایی خطوط 1768 تا 1770 و `view` خطوط 2833/2892/2899 از قبل URL را اعتبارسنجی/حفظ/نمایش می‌دهند.
  - فقط در صورت افزودن provenance/وضعیت URL به JSON views یا پیام نهایی، این بخش‌ها به‌روزرسانی می‌شوند (اختیاری/فاز بعد).
- **`src/main/resources/web/index.html`**
  - برای حداقل راهکار نیازی به تغییر نیست؛ `safeProductUrl` خطوط 334 تا 348 و استفاده در خطوط 485 و 544 URL معتبر را حفظ می‌کند و در نبود URL لینکی نمی‌سازد.
- **تست‌ها و fixtureها (پس از تأیید جداگانه):**
  - `src/test/java/com/basalam/agent/M9HumanEvaluationTest.java` و داده‌های fixture آن: حذف/اصلاح URLهای ساختگی `/p/1001` و مانند آن یا برچسب صریح `fixture`؛ عدم نمایش آن‌ها به‌عنوان لینک واقعی قابل کلیک؛ در صورت تمایل افزودن سناریوی offline با پاسخ fake `GET /v2/products?ids=` برای بررسی استخراج `url`.
  - `src/test/java/com/basalam/HttpBasalamApiTest.java`: افزودن تست برای فراخوانی `GET /v2/products?ids=...` و استخراج `url`، مدیریت `url=null`، خطای resolve و عدم شکست جست‌وجو/جزئیات.
  - `src/test/resources/fixtures/products_search_fallback.json`، `products_v2_cursor.json`، `synthetic_products_v2_documented.json`، `synthetic_products_v2_private_vendor.json`: در صورت لزوم هم‌راستاسازی URLهای نمونه با ساختار canonical مشاهده‌شده یا تأکید بر ساختگی بودن آن‌ها؛ فعلاً دست‌نخورده‌اند.
- **گزارش‌ها:**
  - `reports/BASALAM_PRODUCT_URL_INVESTIGATION.md` (همین فایل، جدید).
  - یادداشت توضیحی کوتاه و برچسب‌دار در `reports/M9_HUMAN_EVALUATION.md` دربارهٔ ساختگی بودن URLهای آفلاین و عدم اثبات دسترسی واقعی؛ پیام‌های اصلی Agent و سناریوها بدون تغییر باقی می‌مانند. گزارش‌های تاریخی M6/M7/M7.1/M7.2/M8 تغییر نمی‌کنند.

## ۱۱. نتیجه‌گیری

- **تشخیص نهایی:** 404های `https://basalam.com/p/1001`، `/p/1002` و `/p/2001` در گزارش M9 ناشی از **URLها و شناسه‌های ساختگی fixtureهای تست** هستند، نه کد production که URL معتبر را به مسیر خراب تبدیل کند. کد production هیچ URLای از product id نمی‌سازد و `ProductUrl` فقط شکل/امنیت URL را بررسی می‌کند.
- **دربارهٔ `/p/{id}`:** این مسیر برای محصول واقعی موجود `2353535` با 301 به `https://basalam.com/arde_asil/product/2353535` ریدایرکت می‌شود، پس یک مسیر قدیمی/ریدایرکتی است؛ اما canonical نیست و برای شناسه‌های ناموجود 404 می‌دهد. مسیر canonical مشاهده‌شده `https://basalam.com/{vendor_identifier}/product/{id}` است و نباید `/p/{id}` را به‌عنوان روش اصلی ساخت لینک در نظر گرفت.
- **دربارهٔ OpenAPI:** سند OpenAPI فقط در پاسخ‌های فهرست محصولات (`GET /v1/products` و `GET /v2/products` با مدل‌های `PublicProductListItemResponse`/`PrivateProductListItemResponse`) فیلد `url` محصول را تعریف کرده است؛ `POST /v1/products/search` schema پاسخ مستند ندارد و در نمونه واقعی `url` ندارد؛ `GET /v1/products/{id}` نیز فیلد `url` ندارد. هیچ endpoint اختصاصی resolve URL و هیچ فیلد permalink/canonical جداگانه‌ای در سند نیست.
- **گام بعدی پیشنهادی:** بدون افزودن ابزار جدید یا وابستگی جدید، در `HttpBasalamApi` از `GET /v2/products?ids=...` (که از قبل در allowlist و client است) برای enrich کردن `productUrl` از فیلد `url` پاسخ API استفاده شود؛ در نبود/خطای URL همان پیام «لینک در دسترس نیست» حفظ شود و هرگز URL از شناسه ساخته نشود. سپس fixtureها و گزارش M9 از نظر تفکیک URL ساختگی/API-provided/live-verified اصلاح شوند.

این فایل فقط گزارش investigation است و هیچ تغییر production، تست یا fixtureای در این مرحله اعمال نشده است؛ اصلاح پیشنهادی نیازمند تأیید جداگانه است.
