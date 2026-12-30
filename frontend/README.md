# Basalam Shopping Agent – Frontend

رابط کاربری تک‌صفحه‌ای، فارسی و راست‌به‌چپ برای دستیار خرید باسلام.

## پیش‌نیازها

- Node.js `20.19+` یا `22.12+` (موردنیاز Vite 8)
- npm
- برای حالت عادی: بک‌اند Java روی `127.0.0.1:8080` با پیکربندی معتبر LLM و باسلام

## اجرا

ابتدا بک‌اند را در ریشهٔ پروژه اجرا کنید:

```bash
mvn -q compile exec:java
```

سپس فرانت‌اند:

```bash
cd frontend
npm install
npm run dev
```

سپس `http://localhost:5173` را باز کنید. حالت پیش‌فرض **real** است و درخواست‌ها از طریق پروکسی هم‌مبدأ `/api` در Vite به بک‌اند Java روی `http://127.0.0.1:8080` می‌رسند. اگر بک‌اند در دسترس نباشد، خطای فارسی نمایش داده می‌شود و هیچ fallback خودکاری به mock وجود ندارد.

## اسکریپت‌ها

```bash
npm run dev        # اجرای محلی Vite
npm run typecheck  # بررسی TypeScript
npm run build      # بررسی TypeScript + ساخت نسخهٔ production در dist/
npm run preview    # پیش‌نمایش نسخهٔ ساخته‌شده
```

## پیکربندی

از `frontend/.env.example` یک فایل `frontend/.env` بسازید:

```dotenv
VITE_AGENT_MODE=real
VITE_API_BASE_URL=/api
```

| متغیر | مقدارها | توضیح |
|---|---|---|
| `VITE_AGENT_MODE` | `real` (پیش‌فرض) یا `mock` | در `real` آداپتور واقعی به بک‌اند Java متصل می‌شود. `mock` فقط برای توسعه/آزمون صریح است و با برچسب «حالت نمایشی» در UI مشخص می‌شود. |
| `VITE_API_BASE_URL` | پیش‌فرض `/api` | آدرس پایهٔ API جاوا. `/api` هم‌مبدأ است و پروکسی Vite آن را به `http://127.0.0.1:8080` می‌فرستد. |

> برای مرورگر از آدرس مطلق cross-origin مانند `http://localhost:8080/api` استفاده نکنید؛ بک‌اند CORS/OPTIONS ندارد. در production فرانت‌اند ساخته‌شده و بک‌اند باید پشت یک origin/ریورس‌پروکسی مشترک سرو شوند.

## قرارداد واقعی بک‌اند

آداپتور واقعی در `src/services/agentApi.ts` از چرخهٔ نشست asynchronous بک‌اند استفاده می‌کند:

```http
POST {VITE_API_BASE_URL}/request
Content-Type: application/json

{ "text": "متن دقیق درخواست کاربر" }
```

پاسخ شروع:

```json
{ "sessionId": "uuid", "state": "UNDERSTAND" }
```

سپس وضعیت با polling خوانده می‌شود:

```http
GET {VITE_API_BASE_URL}/state?sessionId=uuid
```

پاسخ `view(session)` بک‌اند شامل `state`، `busy`، `progress`، `awaitingUser`، `error` و `recommendations` است. آداپتور:

- تا رسیدن به `PRESENT` (وقتی `busy=false`) یا `FAILED` polling می‌کند؛
- پیام‌های واقعی `progress` را به‌صورت event های timeline نمایش می‌دهد (بدون ساخت رویداد جعلی)؛
- توصیه‌ها را به `RecommendedProduct` نگاشت می‌کند: `id → id`، `title → name`، `summary → description`، `priceDisplay → priceLabel`، `imageUrl → imageUrl`، `productUrl → productUrl` (فقط لینک معتبر باسلام)، `vendor → sellerName`؛
- قیمت خام ریالی را مستقیماً به‌عنوان تومان نمایش نمی‌دهد؛ اگر `priceDisplay` موجود باشد همان استفاده می‌شود و فقط در نبود آن تبدیل صریح ریال به تومان انجام می‌شود؛
- در صورت `awaitingUser=true` فعلاً خطای روشن نمایش می‌دهد (پاسخ‌دهی به پرسش در فاز بعدی است).

## حالت Mock

برای آزمون صریح بدون بک‌اند می‌توانید `VITE_AGENT_MODE=mock` را در `frontend/.env` قرار دهید. آداپتور mock در `src/services/mockAgent.ts` جدا است و فقط در همین حالت بارگذاری می‌شود؛ build عادی به داده‌های mock وابسته نیست.

## نکته‌های امنیت و خرید

- فقط متغیرهای با پیشوند `VITE_` به مرورگر ارسال می‌شوند؛ هیچ کلید یا توکن LLM/باسلامی در env فرانت‌اند قرار ندهید.
- هندلر خرید در `src/services/purchaseApi.ts` به‌صورت placeholder و ایزوله نگه داشته شده است. خرید در این مرحله فعال نیست و هیچ endpoint مربوط به checkout/payment فراخوانی نمی‌شود.
- لوگوی اصلی در `frontend/Baasalaam.png` حفظ شده و نسخهٔ سرو‌شوندهٔ آن در `frontend/public/Baasalaam.png` قرار دارد (مسیر `/Baasalaam.png`).
