package com.basalam.agent;

import com.basalam.checkout.CheckoutStart;
import com.basalam.checkout.PaymentService;
import com.basalam.llm.LlmMessage;
import com.basalam.llm.LlmUsage;
import com.basalam.model.Invoice;
import com.basalam.model.Product;
import com.basalam.model.WalletBalance;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * One session per shopping request. resetForNewRequest() clears the full history
 * including clarification, selection and confirmation.
 */
public class AgentSession {
    public final String id = UUID.randomUUID().toString();
    public AgentState state = AgentState.UNDERSTAND;
    public final List<LlmMessage> history = new ArrayList<>();
    public final List<String> progress = new ArrayList<>();
    public final Map<Long, Product> candidates = new LinkedHashMap<>();
    public final Set<Long> seenProductIds = new LinkedHashSet<>();
    public final Map<Long, Product> detailedProducts = new LinkedHashMap<>();
    public final Set<Long> detailRequested = new LinkedHashSet<>();
    public final List<Recommendation> recommendations = new ArrayList<>();

    public String originalRequest;
    public Long budgetToman;
    public boolean awaitingUser;
    public int askUserCount;
    public int searchRounds;
    public Deadline deadline;
    public String assistantMessage;
    public String error;
    public boolean busy;
    public LlmUsage usage = LlmUsage.zero();

    public Product selectedProduct;
    public CheckoutStart checkoutStart;
    public Invoice currentInvoice;
    public WalletBalance walletBalance;
    public PaymentService.PendingConfirmation pendingConfirmation;
    public PaymentService.PaymentOutcome paymentOutcome;
    public String checkoutMessage;
    public String paymentMessage;
    public String redirectUrl;
    public boolean paymentStarted;
    public boolean paymentCompleted;
    public long updatedAtMs = System.currentTimeMillis();

    public synchronized void resetForNewRequest() {
        state = AgentState.UNDERSTAND;
        history.clear();
        progress.clear();
        candidates.clear();
        seenProductIds.clear();
        detailedProducts.clear();
        detailRequested.clear();
        recommendations.clear();
        originalRequest = null;
        budgetToman = null;
        awaitingUser = false;
        askUserCount = 0;
        searchRounds = 0;
        deadline = null;
        assistantMessage = null;
        error = null;
        busy = false;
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
