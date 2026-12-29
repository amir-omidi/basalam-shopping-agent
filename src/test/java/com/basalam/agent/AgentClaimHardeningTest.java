package com.basalam.agent;

import com.basalam.basalam.BasalamApi;
import com.basalam.checkout.CheckoutGateway;
import com.basalam.checkout.PaymentAttemptLog;
import com.basalam.checkout.PaymentResult;
import com.basalam.checkout.PaymentService;
import com.basalam.config.AppConfig;
import com.basalam.llm.LlmMessage;
import com.basalam.llm.LlmResponse;
import com.basalam.llm.LlmToolCall;
import com.basalam.llm.LlmUsage;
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
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Milestone 4.1 regression coverage for F1: claim-taking checkout/payment entry
 * points validate claim ownership, reject stale/foreign/released claims before I/O,
 * never clear another claim, and discard I/O results after claim release or reset.
 */
class AgentClaimHardeningTest {
    @TempDir
    Path tempDir;

    private ShoppingAgent agent(AppConfig config, FakeLlmClient llm, BasalamApi api, CheckoutGateway gateway) {
        PaymentService paymentService = new PaymentService(config, gateway,
                new PaymentAttemptLog(tempDir.resolve("attempts-" + System.nanoTime() + ".log")));
        return new ShoppingAgent(config, llm, api, gateway, paymentService);
    }

    private static LlmResponse stop(String content) {
        return new LlmResponse(LlmMessage.assistant(content), new LlmUsage(1, 1, 2), "stop");
    }

    private static LlmResponse toolCalls(LlmToolCall... calls) {
        return new LlmResponse(LlmMessage.assistantToolCalls(null, List.of(calls)),
                new LlmUsage(1, 1, 2), "tool_calls");
    }

    private static FakeLlmClient productFlowLlm() {
        return new FakeLlmClient((req, idx) -> switch (idx) {
            case 0 -> toolCalls(FakeLlmClient.call("s1", "search_products", FakeLlmClient.args("q", "هدیه")));
            case 1 -> toolCalls(FakeLlmClient.call("d1", "get_product_details", FakeLlmClient.args("product_id", 1)));
            case 2 -> toolCalls(FakeLlmClient.call("r1", "recommend", FakeLlmClient.args("products",
                    List.of(Map.of("product_id", 1, "reason", "مناسب")))));
            default -> stop("پایانی");
        });
    }

    private static AgentSession readyForCheckout(ShoppingAgent agent, FakeBasalamApi api) {
        api.searchResults.add(TestData.product(1, "کتاب هدیه", 150_000L));
        AgentSession session = agent.newSession();
        agent.startNewRequest(session, "هدیه تا ۲۰۰ هزار تومان");
        assertEquals(AgentState.PRESENT, session.state);
        agent.selectProduct(session, 1);
        assertEquals(AgentState.CONFIRM_PAYMENT, session.state);
        assertNotNull(session.currentInvoice);
        assertNotNull(session.pendingConfirmation);
        return session;
    }

    private static AgentSession readyForVerify(ShoppingAgent agent, FakeBasalamApi api, RecordingGateway gateway) {
        AgentSession session = readyForCheckout(agent, api);
        gateway.payResult = PaymentResult.redirect("https://example.test/pay", "redirect");
        agent.confirmPayment(session, session.pendingConfirmation.confirmationId());
        assertEquals(AgentState.VERIFY, session.state);
        assertNotNull(session.paymentOutcome);
        assertEquals(PaymentService.OutcomeStatus.PENDING_REDIRECT, session.paymentOutcome.status());
        return session;
    }

    @Test
    void activeClaimIsAcceptedAndStaleForeignOrReplacementClaimsAreRejectedWithoutIo() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        RecordingGateway gateway = new RecordingGateway(true);
        try (ShoppingAgent agent = agent(config, productFlowLlm(), api, gateway)) {
            AgentSession session = readyForCheckout(agent, api);
            assertEquals(1, gateway.loadInvoiceCalls);
            assertEquals(1, gateway.balanceCalls);

            // refreshCheckout accepts its own active claim.
            ShoppingAgent.OperationClaim refreshClaim = agent.tryClaimOperation(session);
            assertNotNull(refreshClaim);
            agent.refreshCheckout(session, refreshClaim);
            agent.releaseOperation(refreshClaim);
            assertEquals(2, gateway.loadInvoiceCalls);
            assertEquals(2, gateway.balanceCalls);
            assertEquals(AgentState.CONFIRM_PAYMENT, session.state);
            assertNotNull(session.pendingConfirmation);
            assertFalse(session.busy);

            // Released (stale) claim is rejected without I/O or mutation.
            long invoiceId = session.currentInvoice.id();
            String confirmationId = session.pendingConfirmation.confirmationId();
            int progressBeforeReject = session.progress.size();
            assertThrows(IllegalStateException.class, () -> agent.refreshCheckout(session, refreshClaim));
            assertEquals(2, gateway.loadInvoiceCalls);
            assertEquals(2, gateway.balanceCalls);
            assertEquals(AgentState.CONFIRM_PAYMENT, session.state);
            assertEquals(invoiceId, session.currentInvoice.id());
            assertEquals(confirmationId, session.pendingConfirmation.confirmationId());
            assertEquals(progressBeforeReject, session.progress.size());
            assertFalse(session.busy);

            // A rejected stale claim must not release/overwrite a newer active claim.
            ShoppingAgent.OperationClaim replacement = agent.tryClaimOperation(session);
            assertNotNull(replacement);
            assertThrows(IllegalStateException.class, () -> agent.refreshCheckout(session, refreshClaim));
            assertSame(replacement, session.activeOperation);
            assertTrue(session.busy);
            assertEquals(2, gateway.loadInvoiceCalls);
            agent.releaseOperation(replacement);
            assertFalse(session.busy);

            // A claim owned by a different session is rejected and stays owned by that session.
            AgentSession other = agent.newSession();
            ShoppingAgent.OperationClaim foreign = agent.tryClaimOperation(other);
            assertNotNull(foreign);
            assertThrows(IllegalStateException.class, () -> agent.refreshCheckout(session, foreign));
            assertSame(foreign, other.activeOperation);
            assertTrue(other.busy);
            assertNull(session.activeOperation);
            assertFalse(session.busy);
            assertEquals(2, gateway.loadInvoiceCalls);

            // confirmPayment rejects stale/foreign/replacement claims before any pay I/O.
            int progressBeforeConfirmReject = session.progress.size();
            assertThrows(IllegalStateException.class,
                    () -> agent.confirmPayment(session, confirmationId, refreshClaim));
            assertEquals(0, gateway.payCalls);
            assertNull(session.paymentOutcome);
            assertNull(session.paymentMessage);
            assertEquals(AgentState.CONFIRM_PAYMENT, session.state);
            assertEquals(confirmationId, session.pendingConfirmation.confirmationId());
            assertEquals(progressBeforeConfirmReject, session.progress.size());

            ShoppingAgent.OperationClaim confirmReplacement = agent.tryClaimOperation(session);
            assertNotNull(confirmReplacement);
            assertThrows(IllegalStateException.class,
                    () -> agent.confirmPayment(session, confirmationId, refreshClaim));
            assertSame(confirmReplacement, session.activeOperation);
            assertTrue(session.busy);
            assertEquals(0, gateway.payCalls);
            agent.releaseOperation(confirmReplacement);

            assertThrows(IllegalStateException.class,
                    () -> agent.confirmPayment(session, confirmationId, foreign));
            assertSame(foreign, other.activeOperation);
            assertTrue(other.busy);
            assertNull(session.activeOperation);
            assertEquals(0, gateway.payCalls);

            // confirmPayment accepts its own active claim and moves to VERIFY.
            gateway.payResult = PaymentResult.redirect("https://example.test/pay", "redirect");
            ShoppingAgent.OperationClaim confirmClaim = agent.tryClaimOperation(session);
            assertNotNull(confirmClaim);
            agent.confirmPayment(session, confirmationId, confirmClaim);
            agent.releaseOperation(confirmClaim);
            assertEquals(1, gateway.payCalls);
            assertEquals(AgentState.VERIFY, session.state);
            assertNotNull(session.paymentOutcome);
            assertEquals(PaymentService.OutcomeStatus.PENDING_REDIRECT, session.paymentOutcome.status());
            assertFalse(session.busy);

            // verifyPayment rejects stale/foreign/replacement claims before verify I/O.
            int verifyCallsBefore = gateway.verifyCalls;
            int progressBeforeVerifyReject = session.progress.size();
            assertThrows(IllegalStateException.class, () -> agent.verifyPayment(session, confirmClaim));
            assertEquals(verifyCallsBefore, gateway.verifyCalls);
            assertEquals(AgentState.VERIFY, session.state);
            assertEquals(PaymentService.OutcomeStatus.PENDING_REDIRECT, session.paymentOutcome.status());
            assertFalse(session.paymentCompleted);
            assertEquals(progressBeforeVerifyReject, session.progress.size());

            ShoppingAgent.OperationClaim verifyReplacement = agent.tryClaimOperation(session);
            assertNotNull(verifyReplacement);
            assertThrows(IllegalStateException.class, () -> agent.verifyPayment(session, confirmClaim));
            assertSame(verifyReplacement, session.activeOperation);
            assertTrue(session.busy);
            assertEquals(verifyCallsBefore, gateway.verifyCalls);
            agent.releaseOperation(verifyReplacement);

            assertThrows(IllegalStateException.class, () -> agent.verifyPayment(session, foreign));
            assertSame(foreign, other.activeOperation);
            assertTrue(other.busy);
            assertNull(session.activeOperation);
            assertEquals(verifyCallsBefore, gateway.verifyCalls);
            agent.releaseOperation(foreign);

            // verifyPayment accepts its own active claim and completes verification.
            gateway.verifyResult = true;
            ShoppingAgent.OperationClaim verifyClaim = agent.tryClaimOperation(session);
            assertNotNull(verifyClaim);
            agent.verifyPayment(session, verifyClaim);
            agent.releaseOperation(verifyClaim);
            assertEquals(AgentState.DONE, session.state);
            assertTrue(session.paymentCompleted);
            assertEquals(PaymentService.OutcomeStatus.PAID, session.paymentOutcome.status());
            assertTrue(gateway.verifyCalls > verifyCallsBefore);
            assertFalse(session.busy);
        }
    }

    @Test
    void releasedClaimDuringRefreshCheckoutDiscardsIoResult() throws Exception {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean block = new AtomicBoolean(false);
        RecordingGateway gateway = new RecordingGateway(true) {
            @Override
            public Invoice loadInvoiceForProduct(Product product) {
                if (block.get()) {
                    entered.countDown();
                    try {
                        if (!release.await(5, TimeUnit.SECONDS)) {
                            throw new IllegalStateException("release timeout");
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException("interrupted", e);
                    }
                }
                return super.loadInvoiceForProduct(product);
            }
        };
        try (ShoppingAgent agent = agent(config, productFlowLlm(), api, gateway)) {
            AgentSession session = readyForCheckout(agent, api);
            block.set(true);
            ShoppingAgent.OperationClaim claim = agent.tryClaimOperation(session);
            assertNotNull(claim);
            AtomicReference<Throwable> error = new AtomicReference<>();
            Thread worker = new Thread(() -> {
                try {
                    agent.refreshCheckout(session, claim);
                } catch (Throwable t) {
                    error.set(t);
                }
            }, "refresh-released-claim");
            worker.start();
            try {
                assertTrue(entered.await(5, TimeUnit.SECONDS));
                int progressAtBlock = session.progress.size();
                Invoice invoiceAtBlock = session.currentInvoice;
                String pendingAtBlock = session.pendingConfirmation.confirmationId();
                agent.releaseOperation(claim);
                assertFalse(session.busy);
                release.countDown();
                worker.join(3000);
                assertFalse(worker.isAlive(), "worker did not finish");
                assertNull(error.get());
                assertEquals(AgentState.CONFIRM_PAYMENT, session.state);
                assertSame(invoiceAtBlock, session.currentInvoice);
                assertEquals(pendingAtBlock, session.pendingConfirmation.confirmationId());
                assertEquals(progressAtBlock, session.progress.size());
                assertFalse(session.busy);
            } finally {
                release.countDown();
            }
        }
    }

    @Test
    void releasedClaimDuringConfirmPaymentDiscardsOutcome() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        RecordingGateway gateway = new RecordingGateway(true);
        try (ShoppingAgent agent = agent(config, productFlowLlm(), api, gateway)) {
            AgentSession session = readyForCheckout(agent, api);
            gateway.payResult = PaymentResult.redirect("https://example.test/pay", "redirect");
            String confirmationId = session.pendingConfirmation.confirmationId();
            ShoppingAgent.OperationClaim claim = agent.tryClaimOperation(session);
            assertNotNull(claim);
            gateway.onPay = () -> agent.releaseOperation(claim);

            agent.confirmPayment(session, confirmationId, claim);

            assertEquals(1, gateway.payCalls);
            assertFalse(session.busy);
            assertEquals(AgentState.PAY, session.state);
            assertNull(session.paymentOutcome);
            assertNull(session.paymentMessage);
            assertNull(session.redirectUrl);
            assertFalse(session.paymentStarted);
            assertFalse(session.paymentCompleted);
        }
    }

    @Test
    void releasedClaimDuringVerifyPaymentDiscardsOutcome() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        RecordingGateway gateway = new RecordingGateway(true);
        try (ShoppingAgent agent = agent(config, productFlowLlm(), api, gateway)) {
            AgentSession session = readyForVerify(agent, api, gateway);
            gateway.verifyResult = true;
            ShoppingAgent.OperationClaim claim = agent.tryClaimOperation(session);
            assertNotNull(claim);
            gateway.onVerify = () -> agent.releaseOperation(claim);

            agent.verifyPayment(session, claim);

            assertEquals(1, gateway.verifyCalls);
            assertFalse(session.busy);
            assertEquals(AgentState.VERIFY, session.state);
            assertFalse(session.paymentCompleted);
            assertNotNull(session.paymentOutcome);
            assertEquals(PaymentService.OutcomeStatus.PENDING_REDIRECT, session.paymentOutcome.status());
        }
    }

    @Test
    void resetDuringRefreshCheckoutPreventsStaleResultMutation() throws Exception {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean block = new AtomicBoolean(false);
        RecordingGateway gateway = new RecordingGateway(true) {
            @Override
            public Invoice loadInvoiceForProduct(Product product) {
                if (block.get()) {
                    entered.countDown();
                    try {
                        if (!release.await(5, TimeUnit.SECONDS)) {
                            throw new IllegalStateException("release timeout");
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException("interrupted", e);
                    }
                }
                return super.loadInvoiceForProduct(product);
            }
        };
        try (ShoppingAgent agent = agent(config, productFlowLlm(), api, gateway)) {
            AgentSession session = readyForCheckout(agent, api);
            block.set(true);
            ShoppingAgent.OperationClaim claim = agent.tryClaimOperation(session);
            assertNotNull(claim);
            AtomicReference<Throwable> error = new AtomicReference<>();
            Thread worker = new Thread(() -> {
                try {
                    agent.refreshCheckout(session, claim);
                } catch (Throwable t) {
                    error.set(t);
                }
            }, "refresh-reset-race");
            worker.start();
            try {
                assertTrue(entered.await(5, TimeUnit.SECONDS));
                session.resetForNewRequest();
                release.countDown();
                worker.join(3000);
                assertFalse(worker.isAlive(), "worker did not finish");
                assertNull(error.get());
                assertEquals(AgentState.UNDERSTAND, session.state);
                assertNull(session.selectedProduct);
                assertNull(session.currentInvoice);
                assertNull(session.walletBalance);
                assertNull(session.pendingConfirmation);
                assertTrue(session.progress.isEmpty());
                assertFalse(session.busy);
                assertNull(session.activeOperation);
            } finally {
                release.countDown();
            }
        }
    }

    @Test
    void resetDuringConfirmPaymentPreventsStaleOutcomeMutation() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        RecordingGateway gateway = new RecordingGateway(true);
        try (ShoppingAgent agent = agent(config, productFlowLlm(), api, gateway)) {
            AgentSession session = readyForCheckout(agent, api);
            gateway.payResult = PaymentResult.redirect("https://example.test/pay", "redirect");
            String confirmationId = session.pendingConfirmation.confirmationId();
            ShoppingAgent.OperationClaim claim = agent.tryClaimOperation(session);
            assertNotNull(claim);
            gateway.onPay = session::resetForNewRequest;

            agent.confirmPayment(session, confirmationId, claim);

            assertEquals(1, gateway.payCalls);
            assertEquals(AgentState.UNDERSTAND, session.state);
            assertNull(session.selectedProduct);
            assertNull(session.currentInvoice);
            assertNull(session.pendingConfirmation);
            assertNull(session.paymentOutcome);
            assertNull(session.paymentMessage);
            assertNull(session.redirectUrl);
            assertFalse(session.paymentStarted);
            assertFalse(session.paymentCompleted);
            assertTrue(session.progress.isEmpty());
            assertFalse(session.busy);
            assertNull(session.activeOperation);
        }
    }

    @Test
    void resetDuringVerifyPaymentPreventsStaleOutcomeMutation() {
        AppConfig config = TestData.config().build();
        FakeBasalamApi api = new FakeBasalamApi();
        RecordingGateway gateway = new RecordingGateway(true);
        try (ShoppingAgent agent = agent(config, productFlowLlm(), api, gateway)) {
            AgentSession session = readyForVerify(agent, api, gateway);
            gateway.verifyResult = true;
            ShoppingAgent.OperationClaim claim = agent.tryClaimOperation(session);
            assertNotNull(claim);
            gateway.onVerify = session::resetForNewRequest;

            agent.verifyPayment(session, claim);

            assertEquals(1, gateway.verifyCalls);
            assertEquals(AgentState.UNDERSTAND, session.state);
            assertNull(session.selectedProduct);
            assertNull(session.currentInvoice);
            assertNull(session.pendingConfirmation);
            assertNull(session.paymentOutcome);
            assertNull(session.paymentMessage);
            assertFalse(session.paymentCompleted);
            assertTrue(session.progress.isEmpty());
            assertFalse(session.busy);
            assertNull(session.activeOperation);
        }
    }
}
