import type {
  AgentEvent,
  RecommendedProduct,
  ShoppingResponse,
} from '../types/agent';

type SubmitOptions = {
  signal?: AbortSignal;
  onEvent?: (event: AgentEvent) => void;
};

type MockStep = {
  type: string;
  message: string;
  durationMs: number;
};

const MOCK_STEPS: MockStep[] = [
  { type: 'request_received', message: 'درخواست دریافت شد.', durationMs: 240 },
  { type: 'understanding', message: 'در حال تحلیل نیاز کاربر...', durationMs: 420 },
  { type: 'search_started', message: 'جست‌وجوی محصولات در باسلام آغاز شد.', durationMs: 460 },
  { type: 'search_results', message: '۲۰ محصول دریافت شد.', durationMs: 320 },
  { type: 'relevance_check', message: 'در حال ارزیابی ارتباط محصولات...', durationMs: 480 },
  { type: 'diversity_check', message: 'در حال بررسی تنوع پیشنهادها...', durationMs: 400 },
  { type: 'supplementary_search', message: 'جست‌وجوی تکمیلی انجام شد.', durationMs: 340 },
  { type: 'final_selection', message: 'محصولات نهایی انتخاب شدند.', durationMs: 300 },
];

/**
 * Mock products are explicitly labeled as demo data in the UI.
 * Their product URLs are verified Basalam product pages taken from the
 * repository's human-acceptance reports; nothing is fabricated here.
 */
const MOTHER_GIFT_PRODUCTS: RecommendedProduct[] = [
  {
    id: 'mock-68084722',
    name: 'کارت هدیه دیجیتال باسلام طرح روز مادر',
    description:
      'کارت هدیه دیجیتال با مبلغ قابل انتخاب؛ گزینه‌ای سریع و بدون دغدغه برای هدیه‌دادن به مادر.',
    price: 500000,
    priceLabel: 'از ۵۰۰٬۰۰۰ تومان',
    productUrl: 'https://basalam.com/gift-card/product/68084722',
    sellerName: 'کارت هدیه | اعتبار خرید دلخواه',
  },
  {
    id: 'mock-13658640',
    name: 'عطر زنانه لیبر Libre ایو سن لورن',
    description:
      'عطر زنانه با رایحهٔ شیرین و چهارفصل، عرضه‌شده به‌صورت گرمی؛ مناسب هدیه‌ای خوش‌بو و به‌یادماندنی.',
    priceLabel: 'از ۱۳۷٬۷۵۰ تومان',
    productUrl: 'https://basalam.com/atreparifam/product/13658640',
    sellerName: 'عطر پریفام',
  },
  {
    id: 'mock-19339871',
    name: 'عطر زنانه مای وی جورجیو ارمانی',
    description:
      'عطر زنانه با رایحهٔ خنک و شیرین، همراه با بسته‌بندی هدیه؛ انتخابی ظریف برای مناسبت‌های خاص.',
    priceLabel: 'از ۹۱٬۰۱۰ تومان',
    productUrl: 'https://basalam.com/dorniikashop/product/19339871',
    sellerName: 'دلفیوم پرفیوم',
  },
];

const MOUNTAIN_GIFT_PRODUCTS: RecommendedProduct[] = [
  {
    id: 'mock-60189880',
    name: 'جوراب کوهنوردی ضد تعریق ساق بلند مردانه پرواز کد ۲۴',
    description:
      'جوراب ساق‌بلند مخصوص پیمایش‌های طولانی کوهنوردی؛ ضدتعریق، مقاوم در برابر ساییدگی و راحت.',
    price: 599000,
    productUrl: 'https://basalam.com/ganjiiineh/product/60189880',
    sellerName: 'گنجینه کوله پشتی',
  },
  {
    id: 'mock-17720691',
    name: 'کلاه بافت مردانه داخل خز',
    description:
      'کلاه مردانه لبه‌دار بافت با داخل خز، گرم و لطیف؛ مناسب استفاده در روزهای سرد کوه و طبیعت.',
    price: 420000,
    productUrl: 'https://basalam.com/sadra_ninishop/product/17720691',
    sellerName: 'پوشاک و کلاه صدرا',
  },
  {
    id: 'mock-26081959',
    name: 'چراغ قوه هدلایت و پیشانی شارژی LED سه حالته CREE XPE',
    description:
      'هدلایت شارژی با سه لامپ و باتری داخلی؛ مقاوم در برابر مه و مناسب کوهنوردی، کمپینگ و فعالیت‌های شبانه.',
    price: 649000,
    productUrl: 'https://basalam.com/lavazem_janebi_talkhabi/product/26081959',
    sellerName: 'لوازم جانبی تلخابی',
  },
];

const GENERAL_PRODUCTS: RecommendedProduct[] = [
  MOTHER_GIFT_PRODUCTS[0],
  MOUNTAIN_GIFT_PRODUCTS[0],
  MOUNTAIN_GIFT_PRODUCTS[2],
];

function normalizeQuery(query: string): string {
  return query
    .replace(/ي/g, 'ی')
    .replace(/ك/g, 'ک')
    .replace(/\u200c/g, ' ')
    .toLowerCase();
}

function selectMockProducts(query: string): RecommendedProduct[] {
  const normalized = normalizeQuery(query);
  const isMountainRequest =
    normalized.includes('کوه') ||
    normalized.includes('پدر') ||
    normalized.includes('کمپینگ') ||
    normalized.includes('طبیعت');
  if (isMountainRequest) {
    return MOUNTAIN_GIFT_PRODUCTS;
  }
  const isMotherRequest =
    normalized.includes('مادر') ||
    normalized.includes('عطر') ||
    normalized.includes('زنانه');
  if (isMotherRequest) {
    return MOTHER_GIFT_PRODUCTS;
  }
  return GENERAL_PRODUCTS;
}

function wait(ms: number, signal?: AbortSignal): Promise<void> {
  return new Promise((resolve, reject) => {
    if (signal?.aborted) {
      reject(new DOMException('Aborted', 'AbortError'));
      return;
    }
    const timer = window.setTimeout(() => {
      signal?.removeEventListener('abort', onAbort);
      resolve();
    }, ms);
    function onAbort() {
      window.clearTimeout(timer);
      reject(new DOMException('Aborted', 'AbortError'));
    }
    signal?.addEventListener('abort', onAbort, { once: true });
  });
}

let mockRunCounter = 0;

export async function runMockShoppingRequest(
  query: string,
  { signal, onEvent }: SubmitOptions = {},
): Promise<ShoppingResponse> {
  const runId = `mock-${Date.now()}-${++mockRunCounter}`;
  const completedEvents: AgentEvent[] = [];

  for (const [index, step] of MOCK_STEPS.entries()) {
    if (signal?.aborted) {
      throw new DOMException('Aborted', 'AbortError');
    }

    const id = `${runId}-${index}`;
    const timestamp = new Date().toISOString();
    const baseEvent = {
      id,
      type: step.type,
      message: step.message,
      timestamp,
      metadata: { mock: true },
    };

    onEvent?.({ ...baseEvent, status: 'running' });
    await wait(step.durationMs, signal);

    const completedEvent: AgentEvent = { ...baseEvent, status: 'completed' };
    onEvent?.(completedEvent);
    completedEvents.push(completedEvent);
  }

  // A tiny pause lets the final completed state remain observable.
  await wait(180, signal);

  return {
    products: selectMockProducts(query),
    events: completedEvents,
  };
}
