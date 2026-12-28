package com.basalam;

import com.basalam.agent.AgentSession;
import com.basalam.agent.AgentState;
import com.basalam.agent.ShoppingAgent;
import com.basalam.checkout.MockCheckoutGateway;
import com.basalam.checkout.PaymentAttemptLog;
import com.basalam.checkout.PaymentResult;
import com.basalam.checkout.PaymentService;
import com.basalam.config.AppConfig;
import com.basalam.config.PriceUnit;
import com.basalam.model.Invoice;
import com.basalam.model.Product;
import com.basalam.support.FakeBasalamApi;
import com.basalam.support.FakeLlmClient;
import com.basalam.support.RecordingGateway;
import com.basalam.support.TestData;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PaymentFlowTest {
    @TempDir
    Path tempDir;

    private AppConfig realConfig(long maxPaymentAmount, PriceUnit unit) {
        return TestData.config()
                .checkoutMode("manual")
                .enableRealPayment(true)
                .maxPaymentAmountToman(maxPaymentAmount)
                .payDriver("gateway")
                .paymentCallback("https://example.test/callback")
                .priceUnit(unit)
                .build();
    }

    private FakeLlmClient scriptedLlm(long productId) {
        return new FakeLlmClient((req, idx) -> {
            if (idx == 0) {
                return FakeLlmClient.toolCalls(10, 5,
                        FakeLlmClient.call("s", "search_products", FakeLlmClient.args("q", "هدیه")));
            }
            if (idx == 1) {
                return FakeLlmClient.toolCalls(10, 5,
                        FakeLlmClient.call("d", "get_product_details", FakeLlmClient.args("product_id", productId)));
            }
            return FakeLlmClient.toolCalls(10, 5,
                    FakeLlmClient.call("r", "recommend", FakeLlmClient.args("products", List.of(
                            Map.of("product_id", productId, "reason", "گزینه مناسب و باکیفیت")))));
        });
    }

    private record Flow(ShoppingAgent agent, AgentSession session, PaymentAttemptLog log, RecordingGateway gateway) {}

    private Flow prepareFlow(AppConfig config, RecordingGateway gateway, long price, String requestText) {
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(TestData.product(1, "هدیه آزمایشی", price));
        PaymentAttemptLog log = new PaymentAttemptLog(tempDir.resolve("pay-" + System.nanoTime() + ".log"));
        PaymentService paymentService = new PaymentService(config, gateway, log);
        ShoppingAgent agent = new ShoppingAgent(config, scriptedLlm(1), api, gateway, paymentService);
        AgentSession session = agent.newSession();
        agent.startNewRequest(session, requestText);
        assertEquals(AgentState.PRESENT, session.state);
        return new Flow(agent, session, log, gateway);
    }

    @Test
    void noPaymentWithoutExplicitValidConfirmation() {
        AppConfig config = TestData.config().build();
        RecordingGateway gateway = new RecordingGateway(true);
        Flow flow = prepareFlow(config, gateway, 200_000L, "هدیه با ۵۰۰ هزار تومان");

        // Not even in CONFIRM_PAYMENT yet.
        flow.agent().confirmPayment(flow.session(), "anything");
        assertEquals(0, gateway.payCalls);
        assertEquals(AgentState.PRESENT, flow.session().state);

        flow.agent().selectProduct(flow.session(), 1L);
        assertEquals(AgentState.CONFIRM_PAYMENT, flow.session().state);
        assertNotNull(flow.session().pendingConfirmation);
        assertEquals(1, gateway.beginCalls);
        assertEquals(1, gateway.loadInvoiceCalls);
        assertEquals(1, gateway.balanceCalls);

        // Wrong confirmation id is rejected and does not write the attempt log or call pay.
        flow.agent().confirmPayment(flow.session(), "wrong-confirmation-id");
        assertEquals(0, gateway.payCalls);
        assertEquals(AgentState.CONFIRM_PAYMENT, flow.session().state);
        assertEquals(PaymentService.OutcomeStatus.REJECTED_NEEDS_RECONFIRMATION, flow.session().paymentOutcome.status());
        assertTrue(flow.log().readAll().isEmpty());
        assertFalse(flow.session().paymentStarted);
    }

    @Test
    void confirmationIsBoundToExactInvoiceAndAmount() {
        AppConfig config = realConfig(1_000_000, PriceUnit.TOMAN);
        RecordingGateway gateway = new RecordingGateway(false);
        PaymentService service = new PaymentService(config, gateway,
                new PaymentAttemptLog(tempDir.resolve("bound.log")));
        Product product = TestData.product(1, "هدیه", 200_000L);
        Invoice invoice = RecordingGateway.invoiceFor(product, 7001L);
        PaymentService.PendingConfirmation pc = service.prepareConfirmation("s1", product, invoice);

        Invoice changedAmount = new Invoice(7001L, 250_000L, invoice.items(), invoice.recipientAddress(), null, "unpaid");
        PaymentService.PaymentOutcome first = service.confirm("s1", pc.confirmationId(), changedAmount, product, null);
        assertEquals(PaymentService.OutcomeStatus.REJECTED_NEEDS_RECONFIRMATION, first.status());
        assertEquals(0, gateway.payCalls);

        // The confirmation is consumed after a mismatch and cannot be replayed.
        PaymentService.PaymentOutcome replay = service.confirm("s1", pc.confirmationId(), invoice, product, null);
        assertEquals(PaymentService.OutcomeStatus.REJECTED_NEEDS_RECONFIRMATION, replay.status());
        assertEquals(0, gateway.payCalls);

        Invoice changedInvoiceId = new Invoice(7002L, 200_000L, invoice.items(), invoice.recipientAddress(), null, "unpaid");
        PaymentService.PendingConfirmation pc2 = service.prepareConfirmation("s1", product, changedInvoiceId);
        PaymentService.PaymentOutcome second = service.confirm("s1", pc2.confirmationId(), invoice, product, null);
        assertEquals(PaymentService.OutcomeStatus.REJECTED_NEEDS_RECONFIRMATION, second.status());
        assertEquals(0, gateway.payCalls);
    }

    @Test
    void agentReReadsInvoiceAndReasksWhenItChanged() {
        AppConfig config = realConfig(1_000_000, PriceUnit.TOMAN);
        RecordingGateway gateway = new RecordingGateway(false);
        Product product = TestData.product(1, "هدیه", 200_000L);
        AtomicInteger reads = new AtomicInteger();
        gateway.invoiceSupplier = () -> {
            int n = reads.incrementAndGet();
            if (n == 1) return RecordingGateway.invoiceFor(product, 7001L);
            return new Invoice(7002L, 210_000L,
                    List.of(new com.basalam.model.InvoiceItem(1L, product.title(), 1, 210_000L)),
                    "آدرس جدید", null, "unpaid");
        };
        Flow flow = prepareFlow(config, gateway, 200_000L, "هدیه با ۵۰۰ هزار تومان");
        flow.agent().selectProduct(flow.session(), 1L);
        assertEquals(AgentState.CHECKOUT, flow.session().state);
        flow.agent().refreshCheckout(flow.session());
        assertEquals(AgentState.CONFIRM_PAYMENT, flow.session().state);
        String oldConfirmation = flow.session().pendingConfirmation.confirmationId();
        assertEquals(7001L, flow.session().currentInvoice.id());

        flow.agent().confirmPayment(flow.session(), oldConfirmation);

        assertEquals(0, gateway.payCalls);
        assertEquals(AgentState.CONFIRM_PAYMENT, flow.session().state);
        assertEquals(7002L, flow.session().currentInvoice.id());
        assertEquals(210_000L, flow.session().currentInvoice.amount());
        assertNotNull(flow.session().pendingConfirmation);
        assertNotEquals(oldConfirmation, flow.session().pendingConfirmation.confirmationId());
        assertEquals(PaymentService.OutcomeStatus.REJECTED_NEEDS_RECONFIRMATION, flow.session().paymentOutcome.status());
        assertTrue(flow.log().readAll().isEmpty());

        // Confirming the fresh invoice+amount succeeds.
        flow.agent().confirmPayment(flow.session(), flow.session().pendingConfirmation.confirmationId());
        assertEquals(1, gateway.payCalls);
        assertEquals(AgentState.DONE, flow.session().state);
        assertTrue(flow.session().paymentCompleted);
    }

    @Test
    void realPaymentIsFailClosedUnlessExplicitlyConfigured() {
        AppConfig disabled = TestData.config().checkoutMode("manual").enableRealPayment(false).build();
        RecordingGateway gateway = new RecordingGateway(false);
        Flow flow = prepareFlow(disabled, gateway, 200_000L, "هدیه با ۵۰۰ هزار تومان");
        flow.agent().selectProduct(flow.session(), 1L);
        flow.agent().refreshCheckout(flow.session());
        String confirmationId = flow.session().pendingConfirmation.confirmationId();

        flow.agent().confirmPayment(flow.session(), confirmationId);

        assertEquals(0, gateway.payCalls);
        assertEquals(AgentState.CONFIRM_PAYMENT, flow.session().state);
        assertEquals(PaymentService.OutcomeStatus.REJECTED_DISABLED, flow.session().paymentOutcome.status());
        assertTrue(flow.session().paymentMessage.contains("ENABLE_REAL_PAYMENT"));
        assertTrue(flow.log().readAll().isEmpty());
        @SuppressWarnings("unchecked")
        List<String> missing = (List<String>) flow.agent().view(flow.session()).get("missingPaymentSettings");
        assertTrue(missing.contains("ENABLE_REAL_PAYMENT=true"));

        // Enabled but missing driver/callback/max also stays fail-closed.
        AppConfig incomplete = TestData.config().checkoutMode("manual")
                .enableRealPayment(true).maxPaymentAmountToman(1_000_000).build();
        RecordingGateway gateway2 = new RecordingGateway(false);
        PaymentService service2 = new PaymentService(incomplete, gateway2,
                new PaymentAttemptLog(tempDir.resolve("incomplete.log")));
        Product product = TestData.product(1, "هدیه", 200_000L);
        Invoice invoice = RecordingGateway.invoiceFor(product, 7001L);
        PaymentService.PendingConfirmation pc = service2.prepareConfirmation("s2", product, invoice);
        PaymentService.PaymentOutcome outcome = service2.confirm("s2", pc.confirmationId(), invoice, product, null);
        assertEquals(PaymentService.OutcomeStatus.REJECTED_DISABLED, outcome.status());
        assertEquals(0, gateway2.payCalls);
    }

    @Test
    void enforcesMaxPaymentAmountBudgetAndPriceUnits() {
        Product product = TestData.product(1, "هدیه", 200_000L);
        Invoice invoice = RecordingGateway.invoiceFor(product, 7001L);

        // MAX_PAYMENT_AMOUNT
        AppConfig lowMax = realConfig(150_000, PriceUnit.TOMAN);
        RecordingGateway gw1 = new RecordingGateway(false);
        PaymentService s1 = new PaymentService(lowMax, gw1, new PaymentAttemptLog(tempDir.resolve("max.log")));
        PaymentService.PendingConfirmation pc1 = s1.prepareConfirmation("s", product, invoice);
        assertEquals(PaymentService.OutcomeStatus.REJECTED_LIMIT,
                s1.confirm("s", pc1.confirmationId(), invoice, product, 500_000L).status());
        assertEquals(0, gw1.payCalls);

        // User budget
        AppConfig highMax = realConfig(1_000_000, PriceUnit.TOMAN);
        RecordingGateway gw2 = new RecordingGateway(false);
        PaymentService s2 = new PaymentService(highMax, gw2, new PaymentAttemptLog(tempDir.resolve("budget.log")));
        PaymentService.PendingConfirmation pc2 = s2.prepareConfirmation("s", product, invoice);
        assertEquals(PaymentService.OutcomeStatus.REJECTED_LIMIT,
                s2.confirm("s", pc2.confirmationId(), invoice, product, 100_000L).status());
        assertEquals(0, gw2.payCalls);

        // Rial invoice: 2,000,000 Rial = 200,000 Toman.
        AppConfig rialMax = realConfig(150_000, PriceUnit.RIAL);
        RecordingGateway gw3 = new RecordingGateway(false);
        PaymentService s3 = new PaymentService(rialMax, gw3, new PaymentAttemptLog(tempDir.resolve("rial-reject.log")));
        Invoice rialInvoice = new Invoice(7001L, 2_000_000L, invoice.items(), invoice.recipientAddress(), null, "unpaid");
        PaymentService.PendingConfirmation pc3 = s3.prepareConfirmation("s", product, rialInvoice);
        assertEquals(PaymentService.OutcomeStatus.REJECTED_LIMIT,
                s3.confirm("s", pc3.confirmationId(), rialInvoice, product, 500_000L).status());
        assertEquals(0, gw3.payCalls);

        AppConfig rialOk = realConfig(250_000, PriceUnit.RIAL);
        RecordingGateway gw4 = new RecordingGateway(false);
        PaymentService s4 = new PaymentService(rialOk, gw4, new PaymentAttemptLog(tempDir.resolve("rial-ok.log")));
        PaymentService.PendingConfirmation pc4 = s4.prepareConfirmation("s", product, rialInvoice);
        PaymentService.PaymentOutcome ok = s4.confirm("s", pc4.confirmationId(), rialInvoice, product, 250_000L);
        assertEquals(PaymentService.OutcomeStatus.PAID, ok.status());
        assertEquals(1, gw4.payCalls);
    }

    @Test
    void attemptLogIsWrittenBeforeCallAndSuccessNeedsReadConfirmation() {
        AppConfig config = realConfig(1_000_000, PriceUnit.TOMAN);
        RecordingGateway gateway = new RecordingGateway(false);
        PaymentAttemptLog log = new PaymentAttemptLog(tempDir.resolve("attempt-order.log"));
        AtomicBoolean startedLoggedBeforeCall = new AtomicBoolean(false);
        gateway.onPay = () -> startedLoggedBeforeCall.set(
                log.readAll().stream().anyMatch(a -> a.invoiceId() == 7001L
                        && PaymentAttemptLog.STARTED.equals(a.status())));
        gateway.payResult = PaymentResult.success("پرداخت برگشت");
        gateway.verifyResult = false;

        PaymentService service = new PaymentService(config, gateway, log);
        Product product = TestData.product(1, "هدیه", 200_000L);
        Invoice invoice = RecordingGateway.invoiceFor(product, 7001L);
        PaymentService.PendingConfirmation pc = service.prepareConfirmation("s", product, invoice);

        PaymentService.PaymentOutcome outcome = service.confirm("s", pc.confirmationId(), invoice, product, null);

        assertTrue(startedLoggedBeforeCall.get(), "attempt log must exist before pay() is called");
        assertEquals(PaymentService.OutcomeStatus.UNVERIFIED, outcome.status());
        assertEquals(1, gateway.payCalls);
        assertEquals(1, gateway.verifyCalls);
        List<String> statuses = log.readAll().stream().map(PaymentAttemptLog.Attempt::status).toList();
        assertTrue(statuses.contains(PaymentAttemptLog.STARTED));
        assertTrue(statuses.contains(PaymentAttemptLog.CALL_RETURNED));
        assertTrue(statuses.contains(PaymentAttemptLog.UNVERIFIED));
        assertFalse(statuses.contains(PaymentAttemptLog.SUCCESS));

        // A later read confirms payment; no second pay call is made.
        gateway.verifyResult = true;
        PaymentService.PaymentOutcome verified = service.verify(invoice, product, "s");
        assertEquals(PaymentService.OutcomeStatus.PAID, verified.status());
        assertEquals(1, gateway.payCalls);
        assertTrue(log.readAll().stream().anyMatch(a -> PaymentAttemptLog.SUCCESS.equals(a.status())));
    }

    @Test
    void agentReportsSuccessOnlyAfterReadConfirmationAndVerifyNeverPaysAgain() {
        AppConfig config = realConfig(1_000_000, PriceUnit.TOMAN);
        RecordingGateway gateway = new RecordingGateway(false);
        gateway.payResult = PaymentResult.success("پرداخت برگشت");
        gateway.verifyResult = false;
        Flow flow = prepareFlow(config, gateway, 200_000L, "هدیه با ۵۰۰ هزار تومان");
        flow.agent().selectProduct(flow.session(), 1L);
        flow.agent().refreshCheckout(flow.session());
        String confirmationId = flow.session().pendingConfirmation.confirmationId();

        flow.agent().confirmPayment(flow.session(), confirmationId);

        assertEquals(1, gateway.payCalls);
        assertEquals(AgentState.VERIFY, flow.session().state);
        assertFalse(flow.session().paymentCompleted);
        assertEquals(PaymentService.OutcomeStatus.UNVERIFIED, flow.session().paymentOutcome.status());

        gateway.verifyResult = true;
        flow.agent().verifyPayment(flow.session());

        assertEquals(AgentState.DONE, flow.session().state);
        assertTrue(flow.session().paymentCompleted);
        assertEquals(1, gateway.payCalls);
        assertTrue(gateway.verifyCalls >= 2);
        assertEquals(1, flow.log().readAll().stream().filter(a -> PaymentAttemptLog.STARTED.equals(a.status())).count());
    }

    @Test
    void neverPaysTwiceForSameInvoiceOrConfirmation() throws Exception {
        AppConfig config = realConfig(1_000_000, PriceUnit.TOMAN);
        RecordingGateway gateway = new RecordingGateway(false);
        PaymentAttemptLog log = new PaymentAttemptLog(tempDir.resolve("duplicate.log"));
        PaymentService service = new PaymentService(config, gateway, log);
        Product product = TestData.product(1, "هدیه", 200_000L);
        Invoice invoice = RecordingGateway.invoiceFor(product, 7001L);
        PaymentService.PendingConfirmation pc = service.prepareConfirmation("s", product, invoice);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        try {
            Future<PaymentService.PaymentOutcome> f1 = pool.submit(() -> {
                ready.countDown();
                go.await();
                return service.confirm("s", pc.confirmationId(), invoice, product, null);
            });
            Future<PaymentService.PaymentOutcome> f2 = pool.submit(() -> {
                ready.countDown();
                go.await();
                return service.confirm("s", pc.confirmationId(), invoice, product, null);
            });
            ready.await();
            go.countDown();
            PaymentService.PaymentOutcome o1 = f1.get();
            PaymentService.PaymentOutcome o2 = f2.get();
            assertEquals(1, gateway.payCalls, "exactly one concurrent confirmation may pay");
            long paidCount = java.util.stream.Stream.of(o1, o2)
                    .filter(o -> o.status() == PaymentService.OutcomeStatus.PAID).count();
            assertEquals(1, paidCount);
        } finally {
            pool.shutdownNow();
        }

        // A new confirmation for the same invoice is rejected because an attempt was already logged.
        PaymentService.PendingConfirmation pc2 = service.prepareConfirmation("s2", product, invoice);
        PaymentService.PaymentOutcome duplicate = service.confirm("s2", pc2.confirmationId(), invoice, product, null);
        assertEquals(PaymentService.OutcomeStatus.REJECTED_DUPLICATE, duplicate.status());
        assertEquals(1, gateway.payCalls);
    }

    @Test
    void timeoutAndUnknownOutcomeNeverRetryAutomatically() {
        AppConfig config = realConfig(1_000_000, PriceUnit.TOMAN);
        Product product = TestData.product(1, "هدیه", 200_000L);
        Invoice invoice = RecordingGateway.invoiceFor(product, 7001L);

        RecordingGateway throwing = new RecordingGateway(false);
        throwing.payError = new RuntimeException("read timed out");
        throwing.verifyResult = true;
        PaymentAttemptLog log1 = new PaymentAttemptLog(tempDir.resolve("timeout.log"));
        PaymentService s1 = new PaymentService(config, throwing, log1);
        PaymentService.PendingConfirmation pc1 = s1.prepareConfirmation("s", product, invoice);
        PaymentService.PaymentOutcome o1 = s1.confirm("s", pc1.confirmationId(), invoice, product, null);
        assertEquals(PaymentService.OutcomeStatus.UNVERIFIED, o1.status());
        assertEquals(1, throwing.payCalls);
        assertTrue(log1.readAll().stream().anyMatch(a -> PaymentAttemptLog.UNKNOWN.equals(a.status())));

        // After timeout, read state first: verify does not call pay again.
        assertEquals(PaymentService.OutcomeStatus.PAID, s1.verify(invoice, product, "s").status());
        assertEquals(1, throwing.payCalls);

        RecordingGateway unknown = new RecordingGateway(false);
        unknown.payResult = PaymentResult.unknown("وضعیت نامشخص");
        PaymentService s2 = new PaymentService(config, unknown, new PaymentAttemptLog(tempDir.resolve("unknown.log")));
        PaymentService.PendingConfirmation pc2 = s2.prepareConfirmation("s", product, invoice);
        PaymentService.PaymentOutcome o2 = s2.confirm("s", pc2.confirmationId(), invoice, product, null);
        assertEquals(PaymentService.OutcomeStatus.UNVERIFIED, o2.status());
        assertEquals(1, unknown.payCalls);
    }

    @Test
    void redirectResultShowsLinkThenVerifies() {
        AppConfig config = realConfig(1_000_000, PriceUnit.TOMAN);
        RecordingGateway gateway = new RecordingGateway(false);
        gateway.payResult = PaymentResult.redirect("https://gateway.example.test/pay/abc", "به درگاه بروید");
        gateway.verifyResult = false;
        Flow flow = prepareFlow(config, gateway, 200_000L, "هدیه با ۵۰۰ هزار تومان");
        flow.agent().selectProduct(flow.session(), 1L);
        flow.agent().refreshCheckout(flow.session());
        String confirmationId = flow.session().pendingConfirmation.confirmationId();

        flow.agent().confirmPayment(flow.session(), confirmationId);

        assertEquals(AgentState.VERIFY, flow.session().state);
        assertEquals(PaymentService.OutcomeStatus.PENDING_REDIRECT, flow.session().paymentOutcome.status());
        assertEquals("https://gateway.example.test/pay/abc", flow.session().redirectUrl);
        assertFalse(flow.session().paymentCompleted);
        assertEquals(1, gateway.payCalls);

        flow.agent().verifyPayment(flow.session());
        assertEquals(AgentState.VERIFY, flow.session().state);
        assertEquals(1, gateway.payCalls);

        gateway.verifyResult = true;
        flow.agent().verifyPayment(flow.session());
        assertEquals(AgentState.DONE, flow.session().state);
        assertTrue(flow.session().paymentCompleted);
        assertEquals(1, gateway.payCalls);
    }

    @Test
    void mockCheckoutSimulatesEverythingWithNoWriteCalls() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.searchResults.add(TestData.product(1, "هدیه نمایشی", 200_000L));
        MockCheckoutGateway gateway = new MockCheckoutGateway();
        PaymentAttemptLog log = new PaymentAttemptLog(tempDir.resolve("mock.log"));
        PaymentService paymentService = new PaymentService(config, gateway, log);
        ShoppingAgent agent = new ShoppingAgent(config, scriptedLlm(1), api, gateway, paymentService);
        AgentSession session = agent.newSession();
        agent.startNewRequest(session, "هدیه با ۵۰۰ هزار تومان");
        agent.selectProduct(session, 1L);

        assertEquals(AgentState.CONFIRM_PAYMENT, session.state);
        assertNotNull(session.currentInvoice);
        assertNotNull(session.pendingConfirmation);
        Map<String, Object> view = agent.view(session);
        assertEquals(true, view.get("mockMode"));
        @SuppressWarnings("unchecked")
        Map<String, Object> checkout = (Map<String, Object>) view.get("checkout");
        assertNotNull(checkout.get("invoice"));
        assertNotNull(checkout.get("confirmationId"));

        agent.confirmPayment(session, session.pendingConfirmation.confirmationId());

        assertEquals(AgentState.DONE, session.state);
        assertTrue(session.paymentCompleted);
        // Only reads (search/details) ever reached the API; no write endpoint exists in FakeBasalamApi.
        assertTrue(api.calls.stream().allMatch(c -> c.startsWith("search:") || c.startsWith("details:")));
    }
}
