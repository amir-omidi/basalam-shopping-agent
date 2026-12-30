# Basalam Shopping Agent – Frontend

رابط کاربری تک‌صفحه‌ای، فارسی و راست‌به‌چپ برای دستیار خرید باسلام.

## پیش‌نیازها

- Node.js `20.19+` یا `22.12+` (موردنیاز Vite 8)
- npm

## اجرا

```bash
cd frontend
npm install
npm run dev
```

سپس `http://localhost:5173` را باز کنید. در حالت پیش‌فرض، برنامه در **حالت نمایشی (mock)** اجرا می‌شود و به بک‌اند نیاز ندارد؛ نتایج نمونه در رابط کاربری به‌وضوح با برچسب «حالت نمایشی» مشخص می‌شوند.

## اسکریپت‌ها

```bash
npm run dev        # اجرای محلی Vite
npm run typecheck  # بررسی TypeScript
npm run build      # بررسی TypeScript + ساخت نسخهٔ production در dist/
npm run preview    # پیش‌نمایش نسخهٔ ساخته‌شده
```

## حالت Mock و اتصال به API واقعی

از `frontend/.env.example` یک فایل `frontend/.env` بسازید:

```dotenv
VITE_AGENT_MODE=mock
VITE_API_BASE_URL=http://localhost:8080/api
```

| متغیر | مقدارها | توضیح |
|---|---|---|
| `VITE_AGENT_MODE` | `mock` (پیش‌فرض) یا `real` | در `mock` آداپتور ماک ایزوله استفاده می‌شود؛ در `real` درخواست واقعی HTTP ارسال می‌شود. |
| `VITE_API_BASE_URL` | پیش‌فرض `/api` | آدرس پایهٔ API آیندهٔ جاوا. |

در حالت `real`، قرارداد فعلی پیشنهادی در `src/services/agentApi.ts` این است:

```http
POST {VITE_API_BASE_URL}/shopping-requests
Content-Type: application/json

{ "query": "متن دقیق درخواست کاربر" }
```

پاسخ مورد انتظار:

```json
{
  "products": [
    {
      "id": "123",
      "name": "نام محصول",
      "description": "توضیح کوتاه",
      "price": 500000,
      "priceLabel": "۵۰۰٬۰۰۰ تومان",
      "imageUrl": "https://...",
      "productUrl": "https://basalam.com/...",
      "sellerName": "نام فروشنده"
    }
  ],
  "events": [
    {
      "id": "evt-1",
      "type": "search_started",
      "message": "جست‌وجوی محصولات آغاز شد.",
      "timestamp": "2026-12-30T10:00:00.000Z",
      "status": "completed"
    }
  ]
}
```

نکته‌ها:

- فقط متغیرهای با پیشوند `VITE_` به مرورگر ارسال می‌شوند؛ هیچ کلید یا توکنی در env فرانت‌اند قرار ندهید.
- آداپتور mock در `src/services/mockAgent.ts` و آداپتور واقعی در `src/services/agentApi.ts` جدا هستند و نتایجشان هرگز ترکیب نمی‌شود.
- هندلر خرید در `src/services/purchaseApi.ts` به‌صورت placeholder و ایزوله نگه داشته شده تا بعداً به endpoint خرید جاوا متصل شود.
- لوگوی اصلی در `frontend/Baasalaam.png` حفظ شده و نسخهٔ سرو‌شوندهٔ آن در `frontend/public/Baasalaam.png` قرار دارد (مسیر `/Baasalaam.png`).
