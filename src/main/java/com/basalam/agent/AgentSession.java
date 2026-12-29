package com.basalam.agent;

import com.basalam.basalam.ProductSearchPage;
import com.basalam.checkout.CheckoutStart;
import com.basalam.checkout.PaymentService;
import com.basalam.llm.LlmMessage;
import com.basalam.llm.LlmUsage;
import com.basalam.model.Category;
import com.basalam.model.Invoice;
import com.basalam.model.Product;
import com.basalam.model.ShippingInfo;
import com.basalam.model.WalletBalance;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * One session per shopping request. resetForNewRequest() clears the full history
 * including clarification, selection and confirmation.
 */
public class AgentSession {
    public final String id = UUID.randomUUID().toString();
    public volatile AgentState state = AgentState.UNDERSTAND;
    public final List<LlmMessage> history = new ArrayList<>();
    public final List<String> progress = new ArrayList<>();
    public final Map<Long, Product> candidates = new LinkedHashMap<>();
    public final Set<Long> seenProductIds = new LinkedHashSet<>();
    public final Map<Long, Product> detailedProducts = new LinkedHashMap<>();
    public final Set<Long> detailRequested = new LinkedHashSet<>();
    public final List<Recommendation> recommendations = new ArrayList<>();
    final SessionReadCache<SessionReadCache.SearchKey, ProductSearchPage> searchCache = new SessionReadCache<>();
    final SessionReadCache<Boolean, List<Category>> categoryCache = new SessionReadCache<>();
    final SessionReadCache<Long, ShippingInfo> shippingCache = new SessionReadCache<>();
    final SessionReadCache<Long, Product> detailCache = new SessionReadCache<>();
    final Map<Long, Integer> detailAttempts = new LinkedHashMap<>();
    final Map<Long, String> detailFailures = new LinkedHashMap<>();
    final Map<Long, CompletableFuture<Product>> detailPending = new LinkedHashMap<>();
    int detailFetchAttempts;

    public volatile String originalRequest;
    public volatile Long budgetToman;
    public volatile boolean awaitingUser;
    public volatile String pendingQuestionId;
    public volatile String pendingQuestion;
    public volatile int askUserCount;
    public volatile int searchRounds;
    public volatile Deadline deadline;
    public volatile String assistantMessage;
    public volatile String error;
    public volatile boolean busy;
    public volatile LlmUsage usage = LlmUsage.zero();
    // Identity of the active operation claim; package-private lifecycle bookkeeping.
    Object activeOperation;
    long runGeneration;

    public volatile Product selectedProduct;
    public volatile CheckoutStart checkoutStart;
    public volatile Invoice currentInvoice;
    public volatile WalletBalance walletBalance;
    public volatile PaymentService.PendingConfirmation pendingConfirmation;
    public volatile PaymentService.PaymentOutcome paymentOutcome;
    public volatile String checkoutMessage;
    public volatile String paymentMessage;
    public volatile String redirectUrl;
    public volatile boolean paymentStarted;
    public volatile boolean paymentCompleted;
    public volatile long updatedAtMs = System.currentTimeMillis();

    public synchronized void resetForNewRequest() {
        runGeneration++;
        state = AgentState.UNDERSTAND;
        history.clear();
        progress.clear();
        candidates.clear();
        seenProductIds.clear();
        detailedProducts.clear();
        detailRequested.clear();
        recommendations.clear();
        searchCache.clear();
        categoryCache.clear();
        shippingCache.clear();
        detailCache.clear();
        detailAttempts.clear();
        detailFailures.clear();
        detailPending.clear();
        detailFetchAttempts = 0;
        originalRequest = null;
        budgetToman = null;
        awaitingUser = false;
        pendingQuestionId = null;
        pendingQuestion = null;
        askUserCount = 0;
        searchRounds = 0;
        deadline = null;
        assistantMessage = null;
        error = null;
        // busy/activeOperation are owned by the operation claim lifecycle; reset must not
        // clear the claim of the request that is starting.
        usage = LlmUsage.zero();
        selectedProduct = null;
        checkoutStart = null;
        currentInvoice = null;
        walletBalance = null;
        pendingConfirmation = null;
        paymentOutcome = null;
        checkoutMessage = null;
        paymentMessage = null;
        redirectUrl = null;
        paymentStarted = false;
        paymentCompleted = false;
        touch();
    }

    public synchronized void transitionTo(AgentState next) {
        if (state == next) {
            touch();
            return;
        }
        if (!state.canTransitionTo(next)) {
            throw new IllegalStateException("Invalid state transition " + state + " -> " + next);
        }
        state = next;
        touch();
    }

    public synchronized void addProgress(String message) {
        if (message == null || message.isBlank()) return;
        if (progress.size() >= 100) {
            progress.remove(0);
        }
        progress.add(message);
        touch();
    }

    public synchronized void touch() {
        updatedAtMs = System.currentTimeMillis();
    }
}
