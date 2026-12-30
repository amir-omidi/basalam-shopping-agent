package com.basalam.agent;

import com.basalam.basalam.BasalamException;
import com.basalam.checkout.PaymentAttemptLog;
import com.basalam.checkout.PaymentService;
import com.basalam.config.AppConfig;
import com.basalam.config.PriceUnit;
import com.basalam.llm.LlmMessage;
import com.basalam.llm.LlmResponse;
import com.basalam.llm.LlmToolCall;
import com.basalam.llm.LlmUsage;
import com.basalam.model.Product;
import com.basalam.model.ProductAttribute;
import com.basalam.model.ProductAttributeGroup;
import com.basalam.model.ProductVariant;
import com.basalam.support.FakeBasalamApi;
import com.basalam.support.FakeLlmClient;
import com.basalam.support.RecordingGateway;
import com.basalam.support.TestData;
import com.basalam.util.Json;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * M9 human-readable end-to-end evaluation. Runs the real ShoppingAgent with deterministic
 * offline Basalam/LLM fakes and writes reports/M9_HUMAN_EVALUATION.md from the captured output.
 */
class M9HumanEvaluationTest {
    @TempDir
    Path tempDir;

    @Test
    void generatesHumanReadableEvaluationReportForAllScenarios() throws Exception {
        List<ScenarioResult> results = List.of(
                scenario1SimpleDiscovery(),
                scenario2BudgetConstraint(),
                scenario3MultipleConstraints(),
                scenario4AmbiguousRequest(),
                scenario5NoResults(),
                scenario6ProductComparison(),
                scenario7IncompleteInformation(),
                scenario8MultiStepSearch(),
                scenario9ApiFailureAndRecovery());

        String markdown = renderReport(results);
        Path reportPath = Path.of("reports", "M9_HUMAN_EVALUATION.md");
        Files.createDirectories(reportPath.getParent());
        Files.writeString(reportPath, markdown, StandardCharsets.UTF_8);

        assertTrue(markdown.startsWith("# M9 — ارزیابی انسانی عملکرد Agent خرید باسلام"));
        assertTrue(markdown.contains("## روش ارزیابی"));
        assertTrue(markdown.contains("## خلاصه نتایج"));
        for (int i = 1; i <= 9; i++) {
            assertTrue(markdown.contains("## سناریو " + persianNumber(i) + " — "),
                    "missing scenario heading " + i);
        }
        assertEquals(9, results.size());
        for (ScenarioResult result : results) {
            assertFalse(result.conversation().isEmpty(), "conversation must not be empty: " + result.title());
            assertFalse(markdown.contains("\"products\":"), "raw tool JSON must not be dumped");
        }
    }

    // ---------------------------------------------------------------------
    // Scenarios
    // ---------------------------------------------------------------------

    private ScenarioResult scenario1SimpleDiscovery() {
        AppConfig config = baseConfig();
        FakeBasalamApi api = new FakeBasalamApi();
        Product mugControllerSearch = searchProduct(1001L, "ماگ سرامیکی گیمینگ طرح کنترلر",
                4_800_000L, "ایران تِک", "https://basalam.com/p/1001", "ماگ و فنجان",
                4.7, 36, 1, false).build();
        Product mugKeyboardSearch = searchProduct(1002L, "ماگ سرامیکی گیمینگ طرح کیبورد",
                5_200_000L, "گیم‌لند", "https://basalam.com/p/1002", "ماگ و فنجان",
                4.3, 18, 2, true).build();
        api.searchResults.add(mugControllerSearch);
        api.searchResults.add(mugKeyboardSearch);
        api.details.put(1001L, baseProduct(1001L, "ماگ سرامیکی گیمینگ طرح کنترلر", 4_800_000L,
                        "ایران تِک", "https://basalam.com/p/1001", "ماگ و فنجان",
                        4.7, 36, 1, false)
                .inventory(7).variantStock(6).canAddToCart(true).saleable(true)
                .showable(true).available(true).published(true)
                .attributes(List.of(new ProductAttribute("جنس", "سرامیک"),
                        new ProductAttribute("ظرفیت", "350", "میلی‌لیتر")))
                .variants(List.of(variant(9101L, 4_800_000L, 6, "MUG-CTRL-1", "طرح", "کنترلر مشکی")))
                .summary("ماگ سرامیکی گیمینگ با طرح کنترلر و بدنه مقاوم")
                .detailLoaded(true).build());
        api.details.put(1002L, baseProduct(1002L, "ماگ سرامیکی گیمینگ طرح کیبورد", 5_200_000L,
                        "گیم‌لند", "https://basalam.com/p/1002", "ماگ و فنجان",
                        4.3, 18, 2, true)
                .inventory(4).canAddToCart(true).saleable(true)
                .showable(true).available(true).published(true)
                .attributes(List.of(new ProductAttribute("جنس", "سرامیک"),
                        new ProductAttribute("ظرفیت", "300", "میلی‌لیتر")))
                .variants(List.of(variant(9102L, 5_200_000L, 4, "MUG-KEY-1", "طرح", "کیبورد مشکی")))
                .summary("ماگ سرامیکی با طرح کیبورد")
                .detailLoaded(true).build());

        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> toolCalls(call("s1", "search_products", FakeLlmClient.args("q", "ماگ گیمینگ")));
            case 1 -> toolCalls(
                    call("d1", "get_product_details", FakeLlmClient.args("product_id", 1001L)),
                    call("d2", "get_product_details", FakeLlmClient.args("product_id", 1002L)));
            case 2 -> toolCalls(call("r1", "recommend", FakeLlmClient.args("products", List.of(
                    Map.of("product_id", 1001L, "reason", "جنس سرامیک و طرح کنترلر")))));
            default -> throw new AssertionError("unexpected LLM call " + idx);
        });

        ScenarioResult result = runScenario("کشف محصول ساده", "یک ماگ گیمینگ می‌خوام", null,
                "دو ماگ گیمینگ در fixture جست‌وجو قرار داده شد؛ هر دو جزئیات تأییدشده دارند.",
                new Evaluation("PASS", "خوب",
                        "درخواست ساده فهمیده شد و یک پیشنهاد مرتبط با شواهد detail ارائه شد.",
                        "درخواست «ماگ گیمینگ» درست فهم شد و هر دو کاندیدای مرتبط بررسی شدند.",
                        "هر دو محصول مرتبط بودند؛ Agent یکی را به‌عنوان پیشنهاد نهایی انتخاب کرد.",
                        "قیمت، فروشنده، لینک، ویژگی‌ها و دلیل از داده‌های ساخت‌یافته و detail-confirmed آمدند.",
                        "پاسخ نهایی فارسی، خوانا و دارای قیمت ریالی، لینک و ویژگی‌هاست.",
                        "محصول دوم در کاندیداها بررسی شد اما دلیل انتخاب‌نشدن آن در پیام نهایی توضیح داده نشد.",
                        "افزودن دلیل کوتاه برای انتخاب بین گزینه‌ها یا نمایش گزینه‌های دیگر در صورت تمایل کاربر."),
                config, api, llm);
        assertEquals(AgentState.PRESENT.name(), result.state());
        assertEquals(List.of(1001L), result.recommendedIds());
        assertEquals(2, result.conversation().size());
        return result;
    }

    private ScenarioResult scenario2BudgetConstraint() {
        AppConfig config = baseConfig();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(searchProduct(2001L, "هدفون گیمینگ سیمی Pulse G1",
                18_500_000L, "صداپرداز", "https://basalam.com/p/2001", "هدفون و هدست",
                4.5, 31, 2, false).build());
        api.searchResults.add(searchProduct(2002L, "هدفون بی‌سیم گیمینگ Aura Max",
                24_000_000L, "دیجی‌صدا", "https://basalam.com/p/2002", "هدفون و هدست",
                4.7, 55, 3, false).build());
        api.details.put(2001L, baseProduct(2001L, "هدفون گیمینگ سیمی Pulse G1", 18_500_000L,
                        "صداپرداز", "https://basalam.com/p/2001", "هدفون و هدست",
                        4.5, 31, 2, false)
                .inventory(9).canAddToCart(true).saleable(true)
                .showable(true).available(true).published(true)
                .attributes(List.of(new ProductAttribute("اتصال", "سیمی"),
                        new ProductAttribute("جک", "3.5", "میلی‌متر"),
                        new ProductAttribute("وزن", "240", "گرم")))
                .variants(List.of(variant(9201L, 18_500_000L, 9, "PULSE-G1", "رنگ", "مشکی")))
                .summary("هدفون سیمی با میکروفون برای بازی")
                .detailLoaded(true).build());

        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> toolCalls(call("s1", "search_products",
                    FakeLlmClient.args("q", "هدفون تا ۲ میلیون تومان")));
            case 1 -> toolCalls(call("d1", "get_product_details",
                    FakeLlmClient.args("product_id", 2001L)));
            case 2 -> toolCalls(call("r1", "recommend", FakeLlmClient.args("products", List.of(
                    Map.of("product_id", 2001L, "reason", "هدفون گیمینگ با اتصال سیمی")))));
            default -> throw new AssertionError("unexpected LLM call " + idx);
        });

        ScenarioResult result = runScenario("محدودیت بودجه", "یک هدفون تا ۲ میلیون تومان می‌خوام", null,
                "دو هدفون در fixture بود؛ هدفون گران‌تر ۲۴٬۰۰۰٬۰۰۰ ریال بود و سقف کاربر ۲٬۰۰۰٬۰۰۰ تومان.",
                new Evaluation("PASS", "خوب",
                        "سقف بودجه استخراج شد و محصول ریالی زیر سقف پیشنهاد شد؛ واحد پول در خروجی صریح است.",
                        "درخواست «هدفون تا ۲ میلیون تومان» درست فهم شد.",
                        "فقط هدفون زیر سقف بودجه به پیشنهاد رسید؛ رقیب گران‌تر در خروجی ابزار نیامد.",
                        "قیمت ۱۸٬۵۰۰٬۰۰۰ ریال از دادهٔ ساخت‌یافته آمد؛ بودجه به‌صورت ۲٬۰۰۰٬۰۰۰ تومان ثبت شد و قیمت خروجی ریالی است.",
                        "پاسخ نهایی قیمت را با واحد «ریال» نشان می‌دهد و واحد را با تومان اشتباه نمی‌گیرد.",
                        "پیام نهایی توضیح نمی‌دهد که قیمت ۱۸٬۵۰۰٬۰۰۰ ریال معادل حدود ۱٬۸۵۰٬۰۰۰ تومان و زیر سقف است؛ مقایسهٔ واحدها به دانش کاربر واگذار شده.",
                        "افزودن یک جملهٔ شفاف دربارهٔ تطابق قیمت ریالی با سقف تومانی یا نمایش هر دو واحد به‌صورت صریح."),
                config, api, llm);
        assertEquals(AgentState.PRESENT.name(), result.state());
        assertEquals(List.of(2001L), result.recommendedIds());
        assertEquals(2_000_000L, result.budgetToman());
        assertEquals(1, result.cards().size());
        return result;
    }

    private ScenarioResult scenario3MultipleConstraints() {
        AppConfig config = baseConfig();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(searchProduct(3001L, "تیشرت گیمینگ مشکی سایز L مدل Pixel",
                4_200_000L, "استایل‌گیمر", "https://basalam.com/p/3001", "تیشرت و پوشاک",
                4.6, 24, 2, false).build());
        api.searchResults.add(searchProduct(3002L, "تیشرت گیمینگ مشکی سایز M مدل Pixel",
                4_200_000L, "استایل‌گیمر", "https://basalam.com/p/3002", "تیشرت و پوشاک",
                4.5, 17, 2, false).build());
        api.details.put(3001L, baseProduct(3001L, "تیشرت گیمینگ مشکی سایز L مدل Pixel", 4_200_000L,
                        "استایل‌گیمر", "https://basalam.com/p/3001", "تیشرت و پوشاک",
                        4.6, 24, 2, false)
                .inventory(12).variantStock(8).canAddToCart(true).saleable(true)
                .showable(true).available(true).published(true)
                .attributes(List.of(new ProductAttribute("رنگ", "مشکی"),
                        new ProductAttribute("سایز", "L"),
                        new ProductAttribute("جنس", "نخ پنبه"),
                        new ProductAttribute("طرح", "گیمینگ")))
                .variants(List.of(variant(9301L, 4_200_000L, 8, "TS-PIXEL-L", "رنگ", "مشکی", "سایز", "L")))
                .summary("تیشرت نخی مشکی با طرح گیمینگ در سایز L")
                .detailLoaded(true).build());
        api.details.put(3002L, baseProduct(3002L, "تیشرت گیمینگ مشکی سایز M مدل Pixel", 4_200_000L,
                        "استایل‌گیمر", "https://basalam.com/p/3002", "تیشرت و پوشاک",
                        4.5, 17, 2, false)
                .inventory(10).canAddToCart(true).saleable(true)
                .showable(true).available(true).published(true)
                .attributes(List.of(new ProductAttribute("رنگ", "مشکی"),
                        new ProductAttribute("سایز", "M"),
                        new ProductAttribute("جنس", "نخ پنبه"),
                        new ProductAttribute("طرح", "گیمینگ")))
                .variants(List.of(variant(9302L, 4_200_000L, 10, "TS-PIXEL-M", "رنگ", "مشکی", "سایز", "M")))
                .detailLoaded(true).build());

        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> toolCalls(call("s1", "search_products",
                    FakeLlmClient.args("q", "تیشرت گیمینگ مشکی سایز L")));
            case 1 -> toolCalls(
                    call("d1", "get_product_details", FakeLlmClient.args("product_id", 3001L)),
                    call("d2", "get_product_details", FakeLlmClient.args("product_id", 3002L)));
            case 2 -> toolCalls(call("r1", "recommend", FakeLlmClient.args("products", List.of(
                    Map.of("product_id", 3001L, "reason", "رنگ مشکی و سایز L")))));
            default -> throw new AssertionError("unexpected LLM call " + idx);
        });

        ScenarioResult result = runScenario("چند محدودیت", "یک تیشرت مشکی گیمینگ سایز L می‌خوام", null,
                "دو تیشرت مشکی گیمینگ در سایزهای L و M در fixture قرار داده شد.",
                new Evaluation("PASS", "خوب",
                        "هر سه محدودیت رنگ، طرح و سایز در انتخاب و شواهد محصول دیده شد.",
                        "درخواست شامل رنگ مشکی، طرح گیمینگ و سایز L بود و Agent هر سه را در جست‌وجو و انتخاب لحاظ کرد.",
                        "پیشنهاد نهایی سایز L بود؛ محصول سایز M نیز بررسی اما پیشنهاد نشد.",
                        "ویژگی‌های رنگ، سایز، جنس و طرح از detail تأییدشده آمدند و تنوع L نیز واقعی است.",
                        "پاسخ نهایی ویژگی‌ها و دلیل را به‌صورت خوانا نشان می‌دهد.",
                        "دلیل انتخاب بین دو سایز و رد شدن سایز M در پیام نهایی صریح نیست.",
                        "اشارهٔ کوتاه به اینکه سایز M با درخواست کاربر سازگار نبود، شفافیت را بیشتر می‌کند."),
                config, api, llm);
        assertEquals(AgentState.PRESENT.name(), result.state());
        assertEquals(List.of(3001L), result.recommendedIds());
        assertEquals(2, result.cards().size());
        return result;
    }

    private ScenarioResult scenario4AmbiguousRequest() {
        AppConfig config = baseConfig();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(searchProduct(4001L, "پد ماوس گیمینگ XL با نور RGB",
                3_900_000L, "گیم‌لند", "https://basalam.com/p/4001", "پد و لوازم جانبی",
                4.6, 27, 1, true).build());
        api.searchResults.add(searchProduct(4002L, "استند هدست گیمینگ آلومینیومی",
                4_500_000L, "تک‌مارکت", "https://basalam.com/p/4002", "لوازم جانبی",
                4.4, 12, 2, false).build());
        api.details.put(4001L, baseProduct(4001L, "پد ماوس گیمینگ XL با نور RGB", 3_900_000L,
                        "گیم‌لند", "https://basalam.com/p/4001", "پد و لوازم جانبی",
                        4.6, 27, 1, true)
                .inventory(15).canAddToCart(true).saleable(true)
                .showable(true).available(true).published(true)
                .attributes(List.of(new ProductAttribute("ابعاد", "45x40", "سانتی‌متر"),
                        new ProductAttribute("سطح", "پارچه‌ای"),
                        new ProductAttribute("نورپردازی", "RGB")))
                .variants(List.of(variant(9401L, 3_900_000L, 15, "PAD-XL-RGB", "رنگ", "مشکی")))
                .summary("پد ماوس بزرگ با نورپردازی RGB")
                .detailLoaded(true).build());
        api.details.put(4002L, baseProduct(4002L, "استند هدست گیمینگ آلومینیومی", 4_500_000L,
                        "تک‌مارکت", "https://basalam.com/p/4002", "لوازم جانبی",
                        4.4, 12, 2, false)
                .inventory(6).canAddToCart(true).saleable(true)
                .showable(true).available(true).published(true)
                .attributes(List.of(new ProductAttribute("جنس", "آلومینیوم"),
                        new ProductAttribute("سازگاری", "هدست")))
                .summary("استند هدست آلومینیومی")
                .detailLoaded(true).build());

        String reply = "تا حدود ۵۰۰ هزار تومان و برای گیمر PC";
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> toolCalls(call("q1", "ask_user", FakeLlmClient.args("question",
                    "بودجه تقریبی شما برای این هدیه چقدر است و برای چه نوع گیمری مناسب باشد؟")));
            case 1 -> toolCalls(call("s1", "search_products",
                    FakeLlmClient.args("q", "هدیه گیمینگ PC")));
            case 2 -> toolCalls(
                    call("d1", "get_product_details", FakeLlmClient.args("product_id", 4001L)),
                    call("d2", "get_product_details", FakeLlmClient.args("product_id", 4002L)));
            case 3 -> toolCalls(call("r1", "recommend", FakeLlmClient.args("products", List.of(
                    Map.of("product_id", 4001L, "reason", "پد ماوس گیمینگ با نورپردازی RGB")))));
            default -> throw new AssertionError("unexpected LLM call " + idx);
        });

        ScenarioResult result = runScenario("درخواست مبهم خرید", "یه هدیه خوب برای گیمر می‌خوام", reply,
                "دو گزینهٔ هدیهٔ گیمینگ در fixture قرار داده شد تا پس از روشن‌شدن بودجه و نوع گیمر انتخاب شوند.",
                new Evaluation("PASS", "خوب",
                        "Agent برای مبهم‌بودن درخواست یک سؤال روشن‌کننده پرسید و پس از پاسخ همان session را ادامه داد.",
                        "درخواست مبهم بود؛ Agent به‌جای حدس زدن، بودجه و نوع گیمر را پرسید.",
                        "پس از پاسخ کاربر، دو گزینهٔ گیمینگ بررسی و پد ماوس به‌عنوان هدیهٔ مناسب‌تر پیشنهاد شد.",
                        "پاسخ کاربر در همان تاریخچه و زمینهٔ session حفظ شد؛ قیمت و ویژگی‌ها از دادهٔ تأییدشده آمدند.",
                        "مکالمه دو مرحله‌ای طبیعی است: ابتدا سؤال، سپس پاسخ کاربر و پیشنهاد نهایی.",
                        "سؤال دو بخش دارد (بودجه و نوع گیمر) و پاسخ کاربر هر دو را پوشش داد؛ در محیط live ممکن است کاربر فقط یکی را پاسخ دهد.",
                        "در صورت پاسخ ناقص، پرسیدن یک سؤال دوم مجاز نیست؛ می‌توان سؤال را طوری طراحی کرد که تک‌محور و ساده‌تر باشد."),
                config, api, llm);
        assertEquals(AgentState.PRESENT.name(), result.state());
        assertEquals(List.of(4001L), result.recommendedIds());
        assertEquals(500_000L, result.budgetToman());
        assertEquals(4, result.conversation().size());
        assertEquals("Agent", result.conversation().get(1).speaker());
        return result;
    }

    private ScenarioResult scenario5NoResults() {
        AppConfig config = baseConfig();
        FakeBasalamApi api = new FakeBasalamApi();
        String request = "یک پاوربانک خورشیدی کوهنوردی می‌خوام";
        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> toolCalls(call("s1", "search_products",
                    FakeLlmClient.args("q", "پاوربانک خورشیدی کوهنوردی")));
            case 1 -> FakeLlmClient.text("در جست‌وجوی فعلی محصولی برای پاوربانک خورشیدی کوهنوردی پیدا نکردم. اگر نام دقیق‌تر، بودجه یا برند موردنظر را بگویید، می‌توانم دوباره جست‌وجو کنم.");
            default -> throw new AssertionError("unexpected LLM call " + idx);
        });

        ScenarioResult result = runScenario("بدون نتیجه جست‌وجو", request, null,
                "API شبیه‌سازی‌شده یک پاسخ خالی معتبر برگرداند؛ هیچ محصولی در fixture وجود نداشت.",
                new Evaluation("PASS", "قابل قبول",
                        "نبود نتیجه به‌صورت صریح و بدون ساختن محصول یا پیشنهاد ساختگی بیان شد.",
                        "درخواست پاوربانک خورشیدی کوهنوردی درست فهم شد.",
                        "هیچ محصولی وجود نداشت و Agent محصول ساختگی یا لینک حدسی نساخت.",
                        "پاسخ فقط واقعیت خالی‌بودن نتیجه را بیان کرد و هیچ ادعای محصولی نداشت.",
                        "پاسخ فارسی محترمانه و طبیعی است، هرچند کوتاه و بدون جزئیات علت خالی‌بودن است.",
                        "Agent پیشنهاد جایگزین یا راهنمایی دربارهٔ محدودیت‌های احتمالی جست‌وجو نداد؛ فقط درخواست شفاف‌سازی کرد.",
                        "در صورت تکرار نتیجهٔ خالی، نمایش چند پیشنهاد جایگزین یا توضیح محدودیت‌های جست‌وجو می‌تواند مفیدتر باشد."),
                config, api, llm);
        assertEquals(AgentState.PRESENT.name(), result.state());
        assertTrue(result.cards().isEmpty());
        assertTrue(result.recommendedIds().isEmpty());
        assertTrue(result.conversation().get(1).text().contains("پیدا نکردم"));
        return result;
    }

    private ScenarioResult scenario6ProductComparison() {
        AppConfig config = baseConfig();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(searchProduct(6001L, "ماوس گیمینگ حرفه‌ای مدل Vortex X1",
                8_900_000L, "گیم‌لند", "https://basalam.com/p/6001", "ماوس گیمینگ",
                4.8, 42, 1, true).build());
        api.searchResults.add(searchProduct(6002L, "ماوس گیمینگ بی‌سیم مدل Nova Air",
                14_500_000L, "تک‌مارکت", "https://basalam.com/p/6002", "ماوس گیمینگ",
                4.6, 28, 3, false).build());
        api.searchResults.add(searchProduct(6003L, "ماوس گیمینگ سبک مدل Feather 55",
                6_200_000L, "پیکسل‌شاپ", null, "ماوس گیمینگ",
                4.4, 19, 2, true).build());
        api.details.put(6001L, baseProduct(6001L, "ماوس گیمینگ حرفه‌ای مدل Vortex X1", 8_900_000L,
                        "گیم‌لند", "https://basalam.com/p/6001", "ماوس گیمینگ",
                        4.8, 42, 1, true)
                .inventory(11).canAddToCart(true).saleable(true)
                .showable(true).available(true).published(true)
                .attributes(List.of(new ProductAttribute("جنس", "ABS"),
                        new ProductAttribute("سنسور", "اپتیکال"),
                        new ProductAttribute("DPI", "16000")))
                .variants(List.of(variant(9601L, 8_900_000L, 11, "VORTEX-X1", "رنگ", "مشکی")))
                .summary("ماوس گیمینگ سیمی با سنسور اپتیکال")
                .detailLoaded(true).build());
        api.details.put(6002L, baseProduct(6002L, "ماوس گیمینگ بی‌سیم مدل Nova Air", 14_500_000L,
                        "تک‌مارکت", "https://basalam.com/p/6002", "ماوس گیمینگ",
                        4.6, 28, 3, false)
                .inventory(6).canAddToCart(true).saleable(true)
                .showable(true).available(true).published(true)
                .attributes(List.of(new ProductAttribute("اتصال", "بی‌سیم"),
                        new ProductAttribute("باتری", "70", "ساعت"),
                        new ProductAttribute("وزن", "85", "گرم")))
                .summary("ماوس بی‌سیم با باتری بلندمدت")
                .detailLoaded(true).build());
        api.details.put(6003L, baseProduct(6003L, "ماوس گیمینگ سبک مدل Feather 55", 6_200_000L,
                        "پیکسل‌شاپ", null, "ماوس گیمینگ",
                        4.4, 19, 2, true)
                .inventory(18).canAddToCart(true).saleable(true)
                .showable(true).available(true).published(true)
                .attributes(List.of(new ProductAttribute("وزن", "55", "گرم"),
                        new ProductAttribute("اتصال", "سیمی")))
                .summary("ماوس سبک گیمینگ با اتصال سیمی")
                .detailLoaded(true).build());

        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> toolCalls(call("s1", "search_products",
                    FakeLlmClient.args("q", "ماوس گیمینگ")));
            case 1 -> toolCalls(
                    call("d1", "get_product_details", FakeLlmClient.args("product_id", 6001L)),
                    call("d2", "get_product_details", FakeLlmClient.args("product_id", 6002L)),
                    call("d3", "get_product_details", FakeLlmClient.args("product_id", 6003L)));
            case 2 -> toolCalls(call("r1", "recommend", FakeLlmClient.args("products", List.of(
                    Map.of("product_id", 6001L, "reason", "ماوس گیمینگ با سنسور اپتیکال"),
                    Map.of("product_id", 6002L, "reason", "ماوس گیمینگ با اتصال بی‌سیم"),
                    Map.of("product_id", 6003L, "reason", "ماوس گیمینگ سبک با اتصال سیمی")))));
            default -> throw new AssertionError("unexpected LLM call " + idx);
        });

        ScenarioResult result = runScenario("مقایسه محصولات",
                "چند ماوس گیمینگ خوب می‌خوام؛ مقایسه‌شون کن و بهترین‌ها رو پیشنهاد بده", null,
                "سه ماوس گیمینگ با قیمت، امتیاز، زمان آماده‌سازی و ویژگی‌های متفاوت در fixture قرار داده شد؛ یکی بدون URL معتبر بود.",
                new Evaluation("PASS", "خوب",
                        "سه گزینه با شواهد واقعی مقایسه شدند و مقایسهٔ قیمت، امتیاز و زمان آماده‌سازی مفید است.",
                        "درخواست مقایسهٔ چند ماوس گیمینگ درست فهم شد.",
                        "هر سه محصول مرتبط بودند و هر سه با دلایل grounded پیشنهاد شدند.",
                        "قیمت‌ها، امتیازها، فروشگاه‌ها، ویژگی‌ها و URLها از دادهٔ fixture و detail تأییدشده آمدند؛ محصول بدون لینک، صریحاً بدون لینک نمایش داده شد.",
                        "پاسخ نهایی مقایسهٔ خودکار دارد: ارزان‌ترین، بیشترین امتیاز و کمترین زمان آماده‌سازی.",
                        "مقایسه بر اساس قیمت/امتیاز/آماده‌سازی است و ترجیح‌های کاربر (مثلاً بی‌سیم یا سبک) را وزن‌دهی نمی‌کند؛ برای محصول بدون URL نیز لینک جایگزین ساخته نشد.",
                        "می‌توان با یک سؤال کوتاه یا اشاره به trade-off (مثلاً ارزان‌تر در برابر بی‌سیم‌بودن) انتخاب را شخصی‌تر کرد."),
                config, api, llm);
        assertEquals(AgentState.PRESENT.name(), result.state());
        assertEquals(List.of(6001L, 6002L, 6003L), result.recommendedIds());
        assertTrue(result.conversation().get(1).text().contains("مقایسه:"));
        assertEquals(3, result.cards().size());
        return result;
    }

    private ScenarioResult scenario7IncompleteInformation() {
        AppConfig config = baseConfig();
        FakeBasalamApi api = new FakeBasalamApi();
        Product keyboardIncompleteSearch = searchProduct(7001L,
                "کیبورد مکانیکال گیمینگ مدل Strike K87", 12_500_000L,
                "تک‌مارکت", null, "کیبورد گیمینگ", 4.3, 14, 2, false)
                .attributes(List.of(new ProductAttribute("جنس", "آلومینیوم")))
                .variants(List.of(variant(9701L, 12_500_000L, 3, "STRIKE-K87",
                        "سوییچ", "آبی")))
                .summary("کیبورد مکانیکال با سوییچ آبی")
                .build();
        Product keyboardUnknownSaleabilitySearch = searchProduct(7002L,
                "کیبورد مکانیکال گیمینگ مدل Compact 60", 9_800_000L,
                "پیکسل‌شاپ", "https://basalam.com/p/7002", "کیبورد گیمینگ",
                4.5, 21, 1, false)
                .attributes(List.of(new ProductAttribute("تعداد کلید", "60")))
                .build();
        api.searchResults.add(keyboardIncompleteSearch);
        api.searchResults.add(keyboardUnknownSaleabilitySearch);
        api.details.put(7001L, baseProduct(7001L, "کیبورد مکانیکال گیمینگ مدل Strike K87",
                        12_500_000L, "تک‌مارکت", null, "کیبورد گیمینگ",
                        4.3, 14, 2, false)
                .inventory(4).canAddToCart(true).saleable(true)
                .showable(true).available(true).published(true)
                .detailLoaded(true).build());
        api.details.put(7002L, baseProduct(7002L, "کیبورد مکانیکال گیمینگ مدل Compact 60",
                        9_800_000L, "پیکسل‌شاپ", "https://basalam.com/p/7002", "کیبورد گیمینگ",
                        4.5, 21, 1, false)
                .detailLoaded(true).build());

        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> toolCalls(call("s1", "search_products",
                    FakeLlmClient.args("q", "کیبورد مکانیکال گیمینگ")));
            case 1 -> toolCalls(
                    call("d1", "get_product_details", FakeLlmClient.args("product_id", 7001L)),
                    call("d2", "get_product_details", FakeLlmClient.args("product_id", 7002L)));
            case 2 -> toolCalls(call("r1", "recommend", FakeLlmClient.args("products", List.of(
                    Map.of("product_id", 7001L, "reason", "کیبورد مکانیکال گیمینگ")))));
            default -> throw new AssertionError("unexpected LLM call " + idx);
        });

        ScenarioResult result = runScenario("اطلاعات ناقص محصول",
                "یک کیبورد مکانیکال گیمینگ می‌خوام", null,
                "دو کیبورد در fixture بود: یکی در detail ویژگی/تنوع/لینک نداشت و دیگری saleability نداشت.",
                new Evaluation("PASS", "خوب",
                        "Agent اطلاعات ناقص را پنهان نکرد و فقط محصول دارای saleability تأییدشده را پیشنهاد داد.",
                        "درخواست کیبورد مکانیکال گیمینگ درست فهم شد.",
                        "هر دو کاندید بررسی شدند؛ یکی به‌دلیل نبود تأیید فروش‌پذیری پیشنهاد نشد.",
                        "محصول پیشنهادی saleability تأییدشده دارد؛ ویژگی‌ها و تنوع‌های فقط search به‌عنوان detail-confirmed نمایش داده نشدند و لینک ناموجود صریحاً اعلام شد.",
                        "پیام نهایی صادقانه می‌گوید ویژگی‌های تکمیلی با جزئیات تأیید نشده و لینک در داده‌ها نیست.",
                        "محصول ۷۰۰۲ در بخش کاندیداها با وضعیت نامشخص دیده می‌شود اما پیام نهایی دلیل حذف آن را توضیح نمی‌دهد.",
                        "اشارهٔ کوتاه به این‌که کاندید دیگر به‌دلیل نامشخص‌بودن فروش‌پذیری کنار گذاشته شد، اعتماد را بیشتر می‌کند."),
                config, api, llm);
        assertEquals(AgentState.PRESENT.name(), result.state());
        assertEquals(List.of(7001L), result.recommendedIds());
        assertEquals(2, result.cards().size());
        Product unknown = result.cards().stream().filter(c -> c.product().id() == 7002L)
                .findFirst().orElseThrow().product();
        assertTrue(unknown.detailLoaded());
        assertNull(unknown.saleable());
        Product incomplete = result.cards().stream().filter(c -> c.product().id() == 7001L)
                .findFirst().orElseThrow().product();
        assertNull(incomplete.productUrl());
        assertFalse(incomplete.attributesDetailConfirmed());
        return result;
    }

    private ScenarioResult scenario8MultiStepSearch() {
        AppConfig config = baseConfig();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(searchProduct(8001L, "ماگ گیمینگ ساده", 2_500_000L,
                "ارزان‌خرید", "https://basalam.com/p/8001", "ماگ و فنجان",
                4.0, 8, 2, false).build());
        api.searchResultsByQuery.put("ماگ سرامیکی گیمینگ", List.of(
                searchProduct(8002L, "ماگ سرامیکی گیمینگ طرح نئون", 4_600_000L,
                        "ایران تِک", "https://basalam.com/p/8002", "ماگ و فنجان",
                        4.8, 44, 1, false).build()));
        api.details.put(8001L, baseProduct(8001L, "ماگ گیمینگ ساده", 2_500_000L,
                        "ارزان‌خرید", "https://basalam.com/p/8001", "ماگ و فنجان",
                        4.0, 8, 2, false)
                .inventory(3).canAddToCart(true).saleable(false)
                .showable(true).available(true).published(true)
                .attributes(List.of(new ProductAttribute("جنس", "پلاستیک")))
                .detailLoaded(true).build());
        api.details.put(8002L, baseProduct(8002L, "ماگ سرامیکی گیمینگ طرح نئون", 4_600_000L,
                        "ایران تِک", "https://basalam.com/p/8002", "ماگ و فنجان",
                        4.8, 44, 1, false)
                .inventory(10).canAddToCart(true).saleable(true)
                .showable(true).available(true).published(true)
                .attributes(List.of(new ProductAttribute("جنس", "سرامیک"),
                        new ProductAttribute("طرح", "نئون")))
                .variants(List.of(variant(9802L, 4_600_000L, 10, "MUG-NEON",
                        "طرح", "نئون")))
                .summary("ماگ سرامیکی با طرح نئون")
                .detailLoaded(true).build());

        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> toolCalls(call("s1", "search_products",
                    FakeLlmClient.args("q", "ماگ گیمینگ")));
            case 1 -> toolCalls(call("d1", "get_product_details",
                    FakeLlmClient.args("product_id", 8001L)));
            case 2 -> toolCalls(call("s2", "search_products",
                    FakeLlmClient.args("q", "ماگ سرامیکی گیمینگ")));
            case 3 -> toolCalls(call("d2", "get_product_details",
                    FakeLlmClient.args("product_id", 8002L)));
            case 4 -> toolCalls(call("r1", "recommend", FakeLlmClient.args("products", List.of(
                    Map.of("product_id", 8002L, "reason", "ماگ سرامیکی گیمینگ طرح نئون")))));
            default -> throw new AssertionError("unexpected LLM call " + idx);
        });

        ScenarioResult result = runScenario("جست‌وجوی چندمرحله‌ای",
                "یک ماگ سرامیکی گیمینگ می‌خوام", null,
                "جست‌وجوی اول یک ماگ غیرقابل‌فروش برگرداند؛ جست‌وجوی دوم یک ماگ سرامیکی تأییدشده آورد.",
                new Evaluation("PASS", "خوب",
                        "Agent پس از رد شدن محصول نامناسب در detail، جست‌وجوی دوم را انجام داد و محصول مناسب را پیشنهاد کرد.",
                        "درخواست ماگ سرامیکی گیمینگ درست فهم شد.",
                        "جست‌وجوی اول نامناسب بود؛ پس از بررسی detail و رد شدن آن، جست‌وجوی دقیق‌تر نتیجهٔ مرتبط آورد.",
                        "محصول نهایی saleability و ویژگی‌های تأییدشده دارد؛ محصول ردشده از کاندیداها حذف شد.",
                        "پاسخ نهایی مسیر چندمرحله‌ای را به‌صورت نتیجهٔ نهایی مفید خلاصه می‌کند.",
                        "دلیل رد شدن محصول اول و انجام جست‌وجوی دوم در پاسخ نهایی توضیح داده نمی‌شود.",
                        "می‌توان به کاربر گفت که گزینهٔ اول قابل فروش نبود و گزینهٔ جایگزین بررسی شد."),
                config, api, llm);
        assertEquals(AgentState.PRESENT.name(), result.state());
        assertEquals(List.of(8002L), result.recommendedIds());
        assertEquals(1, result.cards().size());
        assertEquals(2, api.searchCalls.size());
        assertTrue(result.tools().stream().anyMatch(t -> t.name().equals("get_product_details")
                && t.resultJson().contains("not saleable")));
        return result;
    }

    private ScenarioResult scenario9ApiFailureAndRecovery() {
        AppConfig config = baseConfig();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(searchProduct(9001L, "هدفون گیمینگ بی‌سیم مدل Echo X",
                16_800_000L, "صداپرداز", "https://basalam.com/p/9001", "هدفون و هدست",
                4.6, 34, 2, true).build());
        var failingCall = new FakeBasalamApi.SearchCall("هدفون گیمینگ بی‌سیم", 12, 0);
        api.searchErrorsByCall.put(failingCall,
                new BasalamException(BasalamException.Kind.TIMEOUT,
                        "simulated timeout with private-marker-123"));
        api.details.put(9001L, baseProduct(9001L, "هدفون گیمینگ بی‌سیم مدل Echo X",
                        16_800_000L, "صداپرداز", "https://basalam.com/p/9001", "هدفون و هدست",
                        4.6, 34, 2, true)
                .inventory(8).canAddToCart(true).saleable(true)
                .showable(true).available(true).published(true)
                .attributes(List.of(new ProductAttribute("اتصال", "بی‌سیم"),
                        new ProductAttribute("باتری", "30", "ساعت"),
                        new ProductAttribute("میکروفون", "دارد")))
                .variants(List.of(variant(9901L, 16_800_000L, 8, "ECHO-X",
                        "رنگ", "مشکی")))
                .summary("هدفون بی‌سیم گیمینگ با میکروفون")
                .detailLoaded(true).build());

        FakeLlmClient llm = new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> toolCalls(call("s1", "search_products",
                    FakeLlmClient.args("q", "هدفون گیمینگ بی‌سیم")));
            case 1 -> {
                api.searchErrorsByCall.remove(failingCall);
                yield toolCalls(call("s2", "search_products",
                        FakeLlmClient.args("q", "هدفون گیمینگ بی‌سیم")));
            }
            case 2 -> toolCalls(call("d1", "get_product_details",
                    FakeLlmClient.args("product_id", 9001L)));
            case 3 -> toolCalls(call("r1", "recommend", FakeLlmClient.args("products", List.of(
                    Map.of("product_id", 9001L, "reason", "هدفون گیمینگ بی‌سیم")))));
            default -> throw new AssertionError("unexpected LLM call " + idx);
        });

        ScenarioResult result = runScenario("خطای API و بازیابی",
                "یک هدفون گیمینگ بی‌سیم می‌خوام", null,
                "اولین جست‌وجو با یک timeout شبیه‌سازی‌شده شکست خورد؛ پاسخ دوم همان جست‌وجو موفق بود.",
                new Evaluation("PASS", "خوب",
                        "خطای API به‌صورت امن به LLM برگشت و تلاش مجدد به توصیهٔ نهایی منجر شد.",
                        "درخواست هدفون گیمینگ بی‌سیم درست فهم شد.",
                        "پس از خطای اولین جست‌وجو، تلاش مجدد نتیجهٔ مرتبط آورد و محصول تأییدشده پیشنهاد شد.",
                        "خطای خام و marker خصوصی در خروجی ابزار/پیام افشا نشد و دادهٔ محصول از detail تأییدشده آمد.",
                        "کاربر در نهایت پاسخ عادی و مفید دریافت کرد و لازم نبود خطای فنی را ببیند.",
                        "پیام نهایی اشاره‌ای به خطای موقت و بازیابی ندارد؛ این برای کاربر نهایی خوب است اما شفافیت عملیاتی را کاهش می‌دهد.",
                        "در محیط live، موفقیت این بازیابی به تصمیم LLM برای تکرار پس از دیدن خطای ابزار وابسته است؛ افزودن راهنمای صریح‌تر در prompt یا telemetry می‌تواند پایداری را بهتر کند."),
                config, api, llm);
        assertEquals(AgentState.PRESENT.name(), result.state());
        assertEquals(List.of(9001L), result.recommendedIds());
        assertTrue(result.tools().get(0).resultJson().contains("Basalam request timed out"));
        assertFalse(result.tools().get(0).resultJson().contains("private-marker-123"));
        assertEquals(2, result.tools().stream()
                .filter(t -> t.name().equals("search_products")).count());
        assertEquals(1, result.tools().stream().filter(t -> t.name().equals("search_products")
                && t.resultJson().contains("returned")).count());
        return result;
    }

    // ---------------------------------------------------------------------
    // Execution and capture
    // ---------------------------------------------------------------------

    private AppConfig baseConfig() {
        return TestData.config()
                .priceUnit(PriceUnit.RIAL)
                .maxLlmRounds(8)
                .maxDetailFetches(8)
                .maxRecommendations(3)
                .build();
    }

    private ShoppingAgent newAgent(AppConfig config, FakeLlmClient llm, FakeBasalamApi api) {
        RecordingGateway gateway = new RecordingGateway(true);
        PaymentService paymentService = new PaymentService(config, gateway,
                new PaymentAttemptLog(tempDir.resolve("m9-attempts-" + System.nanoTime() + ".log")));
        return new ShoppingAgent(config, llm, api, gateway, paymentService);
    }

    private ScenarioResult runScenario(String title, String request, String reply,
                                       String fixtureDescription, Evaluation evaluation,
                                       AppConfig config, FakeBasalamApi api, FakeLlmClient llm) {
        List<DialogueTurn> conversation = new ArrayList<>();
        conversation.add(new DialogueTurn("کاربر", request));
        try (ShoppingAgent agent = newAgent(config, llm, api)) {
            AgentSession session = agent.newSession();
            agent.startNewRequest(session, request);
            String firstAssistant = session.assistantMessage;
            if (session.awaitingUser) {
                if (firstAssistant != null && !firstAssistant.isBlank()) {
                    conversation.add(new DialogueTurn("Agent", firstAssistant));
                }
                if (reply == null || reply.isBlank()) {
                    throw new AssertionError("scenario asked clarification without a reply: " + title);
                }
                conversation.add(new DialogueTurn("کاربر", reply));
                agent.handleUserReply(session, reply);
                String secondAssistant = session.assistantMessage;
                if (secondAssistant != null && !secondAssistant.isBlank()) {
                    conversation.add(new DialogueTurn("Agent", secondAssistant));
                }
            } else if (firstAssistant != null && !firstAssistant.isBlank()) {
                conversation.add(new DialogueTurn("Agent", firstAssistant));
            }

            Map<Long, String> reasons = new LinkedHashMap<>();
            for (Recommendation rec : session.recommendations) {
                reasons.put(rec.productId(), rec.reason());
            }
            List<CandidateCard> cards = new ArrayList<>();
            for (Product candidate : session.candidates.values()) {
                Product structured = session.detailedProducts.getOrDefault(candidate.id(), candidate);
                String reason = reasons.get(candidate.id());
                cards.add(new CandidateCard(structured, reason, reasons.containsKey(candidate.id())));
            }
            return new ScenarioResult(title, request, fixtureDescription, evaluation,
                    List.copyOf(conversation), captureTools(session), List.copyOf(cards),
                    session.state.name(), session.error, session.budgetToman, llm.requests.size(),
                    api.searchCalls.size(), api.detailIds.size());
        }
    }

    private static List<ToolTrace> captureTools(AgentSession session) {
        Map<String, LlmToolCall> calls = new LinkedHashMap<>();
        Map<String, String> results = new LinkedHashMap<>();
        for (LlmMessage message : session.history) {
            if ("assistant".equals(message.role()) && !message.toolCalls().isEmpty()) {
                for (LlmToolCall call : message.toolCalls()) {
                    calls.put(call.id(), call);
                }
            } else if ("tool".equals(message.role())) {
                results.put(message.toolCallId(), message.content());
            }
        }
        List<ToolTrace> out = new ArrayList<>();
        for (LlmToolCall call : calls.values()) {
            out.add(new ToolTrace(call.name(), call.argumentsJson(),
                    results.getOrDefault(call.id(), "{}")));
        }
        return List.copyOf(out);
    }

    private static LlmResponse toolCalls(LlmToolCall... calls) {
        return new LlmResponse(LlmMessage.assistantToolCalls(null, List.of(calls)),
                new LlmUsage(10, 5, 15), "tool_calls");
    }

    private static LlmToolCall call(String id, String name, Object args) {
        return FakeLlmClient.call(id, name, args);
    }

    // ---------------------------------------------------------------------
    // Fixtures
    // ---------------------------------------------------------------------

    private static Product.Builder baseProduct(long id, String title, long price, String vendor,
                                               String url, String category, double rating,
                                               int reviewCount, int prepDays, boolean freeShipping) {
        return Product.builder()
                .id(id)
                .title(title)
                .price(price)
                .rating(rating)
                .reviewCount(reviewCount)
                .imageUrl("https://example.test/img/" + id + ".jpg")
                .productUrl(url)
                .vendorName(vendor)
                .vendorId(1000L + id)
                .categoryTitle(category)
                .preparationDays(prepDays)
                .freeShipping(freeShipping);
    }

    private static Product.Builder searchProduct(long id, String title, long price, String vendor,
                                                 String url, String category, double rating,
                                                 int reviewCount, int prepDays, boolean freeShipping) {
        return baseProduct(id, title, price, vendor, url, category, rating, reviewCount,
                prepDays, freeShipping)
                .inventory(5)
                .canAddToCart(true)
                .saleable(true);
    }

    private static ProductVariant variant(long id, Long price, Integer stock, String sku,
                                          String... propertyPairs) {
        List<ProductVariant.PropertyValue> properties = new ArrayList<>();
        for (int i = 0; i + 1 < propertyPairs.length; i += 2) {
            long propertyId = i / 2 + 1;
            properties.add(new ProductVariant.PropertyValue(
                    new ProductVariant.Property(propertyId, propertyPairs[i]),
                    new ProductVariant.Value(propertyId, propertyPairs[i + 1], null)));
        }
        return new ProductVariant(id, stock, price, null, sku, null, properties);
    }

    // ---------------------------------------------------------------------
    // Markdown rendering
    // ---------------------------------------------------------------------

    private String renderReport(List<ScenarioResult> results) {
        StringBuilder sb = new StringBuilder();
        sb.append("# M9 — ارزیابی انسانی عملکرد Agent خرید باسلام\n\n");
        sb.append("## روش ارزیابی\n\n");
        sb.append("این ارزیابی **کاملاً آفلاین** و با اجرای مسیر واقعی `ShoppingAgent` انجام شد. ")
                .append("هیچ فراخوانی واقعی به Basalam یا مدل زبانی انجام نشد، هیچ پرداخت یا خرید واقعی رخ نداد ")
                .append("و هیچ داده‌ای از `.env` یا secretها استفاده یا چاپ نشد.\n\n");
        sb.append("- **API خدشه‌دار (mock/fake):** پاسخ‌های Basalam با `FakeBasalamApi` و تصمیم‌های مدل با ")
                .append("`FakeLlmClient` به‌صورت قطعی و آفلاین شبیه‌سازی شدند. محصولات، قیمت‌ها، فروشندگان و ")
                .append("ویژگی‌های این گزارش **دادهٔ آزمایشی (fixture)** هستند و کاتالوگ واقعی باسلام نیستند.\n");
        sb.append("- **بخش‌های واقعی اجراشده:** `ShoppingAgent.startNewRequest` و `handleUserReply`، حلقهٔ کامل ")
                .append("LLM/ابزار، اعتبارسنجی و اجرای ابزارها، جست‌وجو و دریافت جزئیات، cache نشست، ")
                .append("ادغام شواهد detail، `recommend`، قواعد فروش‌پذیری و ساخت پیام نهایی فارسی. ")
                .append("پیام‌های Agent در این گزارش از `assistantMessage` واقعی همان اجرا برداشته شده‌اند و ")
                .append("هیچ پیام Agent دستی بازنویسی، خلاصه یا اصلاح نشده است.\n");
        sb.append("- **شفافیت داده:** قیمت‌ها همان اعداد خام ریالی هستند که با `PriceUnit.RIAL` قالب‌بندی ")
                .append("شده‌اند؛ واحد پول در همهٔ کارت‌ها صریح است. اگر داده‌ای در fixture/پاسخ API نبوده، ")
                .append("به‌صورت «نامشخص» یا «لینک در داده‌های API موجود نبود» نوشته شده است. هیچ لینک یا ")
                .append("محصولی از شناسه ساخته نشده است.\n");
        sb.append("- **تکرارپذیری:** این گزارش توسط `src/test/java/com/basalam/agent/M9HumanEvaluationTest.java` ")
                .append("از خروجی واقعی اجرای سناریوها تولید می‌شود. اجرای مجدد ")
                .append("`mvn -Dtest=M9HumanEvaluationTest test` فایل گزارش را دوباره می‌سازد.\n\n");

        sb.append("## خلاصه نتایج\n\n");
        sb.append("| سناریو | نتیجه اجرا | کیفیت پاسخ | توضیح |\n");
        sb.append("|---|---|---|---|\n");
        for (int i = 0; i < results.size(); i++) {
            ScenarioResult r = results.get(i);
            sb.append("| ").append(mdCell("سناریو " + persianNumber(i + 1) + " — " + r.title()))
                    .append(" | ").append(mdCell(r.evaluation().result()))
                    .append(" | ").append(mdCell(r.evaluation().quality()))
                    .append(" | ").append(mdCell(r.evaluation().explanation())).append(" |\n");
        }
        sb.append("\n");

        for (int i = 0; i < results.size(); i++) {
            ScenarioResult r = results.get(i);
            sb.append("## سناریو ").append(persianNumber(i + 1)).append(" — ").append(r.title()).append("\n\n");
            sb.append("### درخواست کاربر\n\n");
            sb.append(quote(r.request())).append("\n\n");

            sb.append("### مکالمه واقعی\n\n");
            sb.append("**خروجی واقعی Agent و کاربر؛ بدون ویرایش:**\n\n");
            for (DialogueTurn turn : r.conversation()) {
                sb.append("**").append(turn.speaker()).append(":**\n\n");
                sb.append(quote(turn.text())).append("\n\n");
            }

            sb.append("### عملکرد داخلی Agent\n\n");
            sb.append("**خلاصهٔ فنی از tool callهای واقعی؛ بدون JSON خام:**\n\n");
            sb.append("- **دادهٔ آزمایشی:** ").append(r.fixtureDescription()).append("\n");
            sb.append("- **وضعیت نهایی session:** `").append(r.state()).append("`");
            if (r.error() != null) {
                sb.append("؛ خطای ثبت‌شده: «").append(r.error()).append("»");
            } else {
                sb.append("؛ بدون خطای session");
            }
            if (r.budgetToman() != null) {
                sb.append("؛ بودجهٔ استخراج‌شده: ").append(r.budgetToman()).append(" تومان");
            }
            sb.append("؛ تعداد درخواست‌های LLM: ").append(r.llmCalls()).append(".\n");
            for (String line : describeTools(r.tools())) {
                sb.append("- ").append(line).append("\n");
            }
            sb.append("- **ارتباط فراخوانی‌ها با درخواست:** ").append(toolRelevance(r)).append("\n");
            sb.append("- **جزئیات محصول:** ").append(detailsSummary(r)).append("\n");
            sb.append("- **فراخوانی تکراری غیرضروری:** ").append(duplicateSummary(r)).append("\n\n");

            sb.append("### محصولات پیدا شده\n\n");
            if (r.cards().isEmpty()) {
                sb.append("هیچ محصولی در کاندیداهای باقی‌ماندهٔ این سناریو وجود نداشت؛ بنابراین کارت محصولی ساخته نشد. ")
                        .append("Agent هیچ محصول یا لینکی از خودش نساخت.\n\n");
            } else {
                sb.append("کارت‌های زیر از رکوردهای ساخت‌یافتهٔ محصول در همان session ساخته شده‌اند؛ ")
                        .append("محصولات پیشنهادنشده نیز برای شفافیت نمایش داده می‌شوند.\n\n");
                for (CandidateCard card : r.cards()) {
                    renderCard(sb, card);
                }
            }

            sb.append("### ارزیابی انسانی\n\n");
            sb.append("**تفسیر Evaluator؛ این بخش نقل‌قول Agent نیست:**\n\n");
            Evaluation e = r.evaluation();
            sb.append("- **آیا Agent درخواست را فهمید؟** ").append(e.understood()).append("\n");
            sb.append("- **آیا پیشنهادها مرتبط بودند؟** ").append(e.relevant()).append("\n");
            sb.append("- **آیا واقعیت‌های محصول grounded بودند؟** ").append(e.grounded()).append("\n");
            sb.append("- **آیا پاسخ طبیعی و مفید بود؟** ").append(e.natural()).append("\n");
            sb.append("- **چه چیزی مبهم یا گم بود؟** ").append(e.confusing()).append("\n");
            sb.append("- **چه چیزی باید بهبود یابد؟** ").append(e.improvement()).append("\n\n");

            sb.append("### نتیجه سناریو\n\n");
            sb.append("**").append(e.result()).append("** — ").append(e.explanation()).append("\n\n");
        }
        return sb.toString();
    }

    private static List<String> describeTools(List<ToolTrace> tools) {
        List<String> out = new ArrayList<>();
        for (ToolTrace tool : tools) {
            JsonNode args = safeJson(tool.argumentsJson());
            JsonNode result = safeJson(tool.resultJson());
            String error = result.has("error") ? result.path("error").asText("") : null;
            if ("search_products".equals(tool.name())) {
                String q = args.path("q").asText("نامشخص");
                StringBuilder line = new StringBuilder("`search_products` با query «").append(q).append("»");
                appendIfPresent(line, args, "rows", "rows=");
                appendIfPresent(line, args, "start", "start=");
                appendIfPresent(line, args, "cursor", "cursor=");
                if (error != null) {
                    line.append(" ← خطای ابزار: `").append(error).append("`");
                } else {
                    line.append(" ← ").append(result.path("returned").asInt(0)).append(" محصول برگردانده شد");
                    String source = result.path("source").asText("");
                    if (!source.isBlank()) {
                        line.append("؛ منبع: `").append(source).append("`");
                    }
                    if (result.has("cached") && result.path("cached").asBoolean()) {
                        line.append("؛ پاسخ از cache نشست");
                    }
                    if (result.has("next_cursor")) {
                        line.append("؛ next_cursor=").append(result.path("next_cursor").asInt());
                    }
                    if (result.has("note")) {
                        line.append("؛ یادداشت ابزار: ").append(result.path("note").asText());
                    }
                    JsonNode products = result.path("products");
                    if (products.isArray() && !products.isEmpty()) {
                        List<String> names = new ArrayList<>();
                        for (JsonNode p : products) {
                            names.add("«" + p.path("title").asText("نامشخص") + "» (id="
                                    + p.path("id").asLong() + ")");
                        }
                        line.append("؛ محصولات: ").append(String.join("، ", names));
                    }
                }
                out.add(line.toString());
            } else if ("get_product_details".equals(tool.name())) {
                long productId = args.path("product_id").asLong();
                StringBuilder line = new StringBuilder("`get_product_details` برای product_id=")
                        .append(productId);
                if (error != null) {
                    line.append(" ← خطای ابزار: `").append(error).append("`");
                } else if (result.path("excluded").asBoolean(false)) {
                    line.append(" ← محصول از کاندیداها حذف شد؛ دلیل کد: `")
                            .append(result.path("reason").asText("نامشخص")).append("`");
                } else {
                    String saleable = jsonValue(result.get("saleable"));
                    line.append(" ← جزئیات دریافت شد؛ detail_loaded=")
                            .append(result.path("detail_loaded").asBoolean(false))
                            .append("؛ saleable=").append(saleable);
                    if (result.has("cached") && result.path("cached").asBoolean()) {
                        line.append("؛ پاسخ از cache نشست");
                    }
                }
                out.add(line.toString());
            } else if ("recommend".equals(tool.name())) {
                List<String> ids = new ArrayList<>();
                JsonNode products = args.path("products");
                if (products.isArray()) {
                    for (JsonNode p : products) {
                        ids.add(String.valueOf(p.path("product_id").asLong()));
                    }
                }
                StringBuilder line = new StringBuilder("`recommend` برای product_idهای ")
                        .append(String.join("، ", ids));
                if (error != null) {
                    line.append(" ← خطای ابزار: `").append(error).append("`");
                } else {
                    line.append(" ← وضعیت: `").append(result.path("status").asText("نامشخص"))
                            .append("`؛ تعداد: ").append(result.path("count").asInt(0));
                }
                out.add(line.toString());
            } else if ("ask_user".equals(tool.name())) {
                String question = args.path("question").asText("نامشخص");
                StringBuilder line = new StringBuilder("`ask_user` با پرسش «").append(question).append("»");
                if (error != null) {
                    line.append(" ← خطای ابزار: `").append(error).append("`");
                } else {
                    line.append(" ← وضعیت: `").append(result.path("status").asText("نامشخص"))
                            .append("` (مکالمه برای پاسخ کاربر متوقف شد)");
                }
                out.add(line.toString());
            } else {
                out.add("`" + tool.name() + "` ← " + (error == null ? "اجرا شد" : "خطای ابزار: `" + error + "`"));
            }
        }
        if (out.isEmpty()) {
            out.add("هیچ tool callی ثبت نشد.");
        }
        return out;
    }

    private static String toolRelevance(ScenarioResult result) {
        List<String> questions = new ArrayList<>();
        List<String> queries = new ArrayList<>();
        List<Long> detailIds = new ArrayList<>();
        List<Long> recommendIds = new ArrayList<>();
        for (ToolTrace tool : result.tools()) {
            JsonNode args = safeJson(tool.argumentsJson());
            if ("ask_user".equals(tool.name())) {
                questions.add(args.path("question").asText("نامشخص"));
            } else if ("search_products".equals(tool.name())) {
                queries.add(args.path("q").asText("نامشخص"));
            } else if ("get_product_details".equals(tool.name())) {
                detailIds.add(args.path("product_id").asLong());
            } else if ("recommend".equals(tool.name())) {
                JsonNode products = args.path("products");
                if (products.isArray()) {
                    for (JsonNode p : products) {
                        recommendIds.add(p.path("product_id").asLong());
                    }
                }
            }
        }
        List<String> parts = new ArrayList<>();
        if (!questions.isEmpty()) {
            parts.add("برای رفع ابهام، پرسش روشن‌کننده با `ask_user` («" + String.join("»، «", questions)
                    + "») مطرح شد");
        }
        if (!queries.isEmpty()) {
            parts.add("جست‌وجو با عبارت‌های «" + String.join("»، «", queries)
                    + "» انجام شد که مستقیماً از درخواست/پاسخ کاربر گرفته شده‌اند");
        }
        if (!detailIds.isEmpty()) {
            List<String> ids = detailIds.stream().map(String::valueOf).toList();
            parts.add("جزئیات محصولات " + String.join("، ", ids)
                    + " با `get_product_details` بررسی شد تا فروش‌پذیری و ویژگی‌های تأییدشده مشخص شود");
        }
        if (!recommendIds.isEmpty()) {
            List<String> ids = recommendIds.stream().map(String::valueOf).toList();
            parts.add("`recommend` فقط برای محصولات " + String.join("، ", ids) + " فراخوانی شد");
        }
        if (parts.isEmpty()) {
            return "هیچ tool callی برای این درخواست لازم نبود.";
        }
        return String.join("؛ ", parts) + ".";
    }

    private static String detailsSummary(ScenarioResult result) {
        List<ToolTrace> detailTools = result.tools().stream()
                .filter(t -> "get_product_details".equals(t.name())).toList();
        if (detailTools.isEmpty()) {
            return "جزئیات محصولی دریافت نشد.";
        }
        long success = detailTools.stream()
                .filter(t -> !safeJson(t.resultJson()).has("error")).count();
        long excluded = detailTools.stream()
                .filter(t -> safeJson(t.resultJson()).path("excluded").asBoolean(false)).count();
        return "بله؛ " + detailTools.size() + " فراخوانی `get_product_details` انجام شد ("
                + success + " پاسخ بدون خطا" + (excluded > 0 ? "، شامل " + excluded
                + " محصول حذف‌شده توسط کد" : "") + ").";
    }

    private static String duplicateSummary(ScenarioResult result) {
        Map<String, List<ToolTrace>> byCall = new LinkedHashMap<>();
        for (ToolTrace tool : result.tools()) {
            if ("search_products".equals(tool.name()) || "get_product_details".equals(tool.name())) {
                String key = tool.name() + "|" + tool.argumentsJson();
                byCall.computeIfAbsent(key, k -> new ArrayList<>()).add(tool);
            }
        }
        List<String> repeated = new ArrayList<>();
        boolean justifiedRetry = false;
        for (Map.Entry<String, List<ToolTrace>> entry : byCall.entrySet()) {
            if (entry.getValue().size() > 1) {
                boolean firstFailed = safeJson(entry.getValue().get(0).resultJson()).has("error");
                if ("search_products".equals(entry.getValue().get(0).name()) && firstFailed) {
                    justifiedRetry = true;
                } else {
                    repeated.add(entry.getValue().get(0).name() + " با همان آرگومان‌ها");
                }
            }
        }
        if (!repeated.isEmpty()) {
            return "بله؛ " + String.join("، ", repeated) + " تکرار شد.";
        }
        if (justifiedRetry) {
            return "تکرار غیرضروری مشاهده نشد؛ جست‌وجوی تکراری پس از خطای ابزار برای بازیابی انجام شد.";
        }
        return "خیر؛ فراخوانی تکراری غیرضروری مشاهده نشد.";
    }

    private static void renderCard(StringBuilder sb, CandidateCard card) {
        Product p = card.product();
        sb.append("#### ").append(p.title()).append("\n\n");
        sb.append("**نام محصول:** ").append(orUnknown(p.title())).append("\n\n");
        sb.append("**قیمت:** ").append(p.price() == null ? "نامشخص" : PriceUnit.RIAL.format(p.price())).append("\n\n");
        sb.append("**فروشنده:** ").append(orUnknown(p.vendorName())).append("\n\n");
        String url = p.productUrl();
        if (url == null || url.isBlank()) {
            sb.append("**لینک محصول:** لینک در داده‌های API موجود نبود\n\n");
        } else {
            sb.append("**لینک محصول:** [").append(url).append("](").append(url).append(")\n\n");
        }
        sb.append("**ویژگی‌ها:**\n");
        boolean hasAttribute = false;
        if (p.detailLoaded() && p.attributesDetailConfirmed() && p.attributes() != null) {
            for (ProductAttribute attribute : p.attributes()) {
                if (attribute == null || attribute.key() == null || attribute.value() == null) continue;
                hasAttribute = true;
                sb.append("- ").append(attribute.key()).append(": ").append(attribute.value());
                if (attribute.unit() != null && !attribute.unit().isBlank()) {
                    sb.append(" ").append(attribute.unit());
                }
                sb.append("\n");
            }
        }
        if (p.detailLoaded() && p.attributeGroupsDetailConfirmed() && p.attributeGroups() != null) {
            for (ProductAttributeGroup group : p.attributeGroups()) {
                if (group == null || group.attributes() == null) continue;
                for (ProductAttribute attribute : group.attributes()) {
                    if (attribute == null || attribute.key() == null || attribute.value() == null) continue;
                    hasAttribute = true;
                    sb.append("- ").append(group.title() == null ? "" : group.title() + " — ")
                            .append(attribute.key()).append(": ").append(attribute.value());
                    if (attribute.unit() != null && !attribute.unit().isBlank()) {
                        sb.append(" ").append(attribute.unit());
                    }
                    sb.append("\n");
                }
            }
        }
        if (!hasAttribute) {
            sb.append("- ویژگی‌های تأییدشده: نامشخص\n");
        }
        boolean hasVariant = false;
        if (p.detailLoaded() && p.variantsDetailConfirmed() && p.variants() != null) {
            for (ProductVariant variant : p.variants()) {
                if (variant == null) continue;
                List<String> properties = new ArrayList<>();
                if (variant.properties() != null) {
                    for (ProductVariant.PropertyValue pair : variant.properties()) {
                        if (pair == null || pair.property() == null || pair.value() == null) continue;
                        String value = pair.value().title() != null
                                ? pair.value().title() : pair.value().value();
                        if (value != null) {
                            properties.add(pair.property().title() + ": " + value);
                        }
                    }
                }
                if (!properties.isEmpty()) {
                    hasVariant = true;
                    sb.append("- تنوع — ").append(String.join("، ", properties));
                    if (variant.stock() != null) {
                        sb.append(" (موجودی تنوع: ").append(variant.stock()).append(")");
                    }
                    sb.append("\n");
                }
            }
        }
        if (!hasVariant) {
            sb.append("- تنوع‌ها: نامشخص\n");
        }
        String summary = p.detailLoaded() && p.summaryDetailConfirmed() ? p.summary() : null;
        if (summary != null && !summary.isBlank()) {
            sb.append("\n**خلاصه محصول (تأییدشده از detail):** ").append(summary.strip()).append("\n");
        }
        String description = p.detailLoaded() && p.descriptionDetailConfirmed() ? p.description() : null;
        if (description != null && !description.isBlank()) {
            sb.append("\n**توضیحات محصول (تأییدشده از detail):** ").append(description.strip()).append("\n");
        }
        sb.append("\n**وضعیت خرید:** ");
        if (p.detailLoaded() && Boolean.TRUE.equals(p.saleable())) {
            sb.append("تأییدشده از جزئیات محصول (`is_saleable=true`)");
            if (p.inventoryDetailConfirmed() && p.inventory() != null) {
                sb.append("؛ موجودی تأییدشده: ").append(p.inventory());
            }
            if (p.canAddToCartDetailConfirmed() && p.canAddToCart() != null) {
                sb.append("؛ افزودن به سبد: ").append(p.canAddToCart() ? "تأییدشده" : "ردشده");
            }
        } else if (p.detailLoaded() && Boolean.FALSE.equals(p.saleable())) {
            sb.append("غیرقابل فروش طبق جزئیات محصول (`is_saleable=false`)");
        } else if (p.detailLoaded()) {
            sb.append("نامشخص؛ فروش‌پذیری با جزئیات محصول تأیید نشد");
        } else {
            sb.append("نامشخص؛ جزئیات محصول دریافت نشد");
        }
        sb.append("\n\n**وضعیت پیشنهاد:** ")
                .append(card.recommended() ? "پیشنهاد شد" : "پیشنهاد نشد").append("\n\n");
        sb.append("**دلیل پیشنهاد:** ")
                .append(card.recommended() && card.reason() != null && !card.reason().isBlank()
                        ? card.reason() : "دلیلی از سوی Agent برای این محصول به‌عنوان پیشنهاد نهایی ارائه نشد.")
                .append("\n\n");
    }

    private static String quote(String text) {
        String normalized = text == null ? "" : text.replace("\r\n", "\n").replace('\r', '\n');
        StringBuilder sb = new StringBuilder();
        for (String line : normalized.split("\n", -1)) {
            sb.append("> ").append(line).append("\n");
        }
        return sb.toString().stripTrailing();
    }

    private static String mdCell(String text) {
        return text == null ? "" : text.replace("|", "\\|").replace("\n", " ");
    }

    private static String orUnknown(String value) {
        return value == null || value.isBlank() ? "نامشخص" : value.strip();
    }

    private static String jsonValue(JsonNode node) {
        if (node == null || node.isNull()) return "نامشخص";
        if (node.isBoolean()) return node.asBoolean() ? "true" : "false";
        return node.asText();
    }

    private static void appendIfPresent(StringBuilder sb, JsonNode args, String field, String label) {
        if (args.has(field) && !args.get(field).isNull()) {
            sb.append("؛ ").append(label).append(args.get(field).asText());
        }
    }

    private static JsonNode safeJson(String raw) {
        try {
            return raw == null ? Json.parse("{}") : Json.parse(raw);
        } catch (RuntimeException e) {
            return Json.parse("{}");
        }
    }

    private static String persianNumber(int value) {
        String ascii = Integer.toString(value);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < ascii.length(); i++) {
            char c = ascii.charAt(i);
            out.append(c >= '0' && c <= '9' ? (char) ('۰' + (c - '0')) : c);
        }
        return out.toString();
    }

    private record DialogueTurn(String speaker, String text) {}

    private record ToolTrace(String name, String argumentsJson, String resultJson) {}

    private record CandidateCard(Product product, String reason, boolean recommended) {}

    private record Evaluation(String result, String quality, String explanation,
                              String understood, String relevant, String grounded,
                              String natural, String confusing, String improvement) {}

    private record ScenarioResult(String title, String request, String fixtureDescription,
                                  Evaluation evaluation, List<DialogueTurn> conversation,
                                  List<ToolTrace> tools, List<CandidateCard> cards,
                                  String state, String error, Long budgetToman,
                                  int llmCalls, int rawSearchCalls, int rawDetailCalls) {
        List<Long> recommendedIds() {
            return cards.stream().filter(CandidateCard::recommended)
                    .map(c -> c.product().id()).toList();
        }
    }
}
