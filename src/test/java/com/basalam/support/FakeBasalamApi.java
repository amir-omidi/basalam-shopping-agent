package com.basalam.support;

import com.basalam.basalam.BasalamApi;
import com.basalam.basalam.BasalamException;
import com.basalam.basalam.ProductSearchPage;
import com.basalam.model.Category;
import com.basalam.model.CustomerOrder;
import com.basalam.model.Invoice;
import com.basalam.model.PaymentCallResult;
import com.basalam.model.Product;
import com.basalam.model.ShippingInfo;
import com.basalam.model.UserProfile;
import com.basalam.model.WalletBalance;
import com.basalam.util.CancellationToken;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;

/**
 * In-memory fake of BasalamApi for tests. No network, no real writes.
 */
public class FakeBasalamApi implements BasalamApi {
    public final List<String> calls = Collections.synchronizedList(new ArrayList<>());
    public final List<Product> searchResults = new ArrayList<>();
    public final Map<Long, Product> details = new LinkedHashMap<>();
    public final Map<Long, ShippingInfo> shipping = new LinkedHashMap<>();
    public final List<Category> categories = new ArrayList<>();
    public UserProfile me = new UserProfile(4242L, "کاربر آزمایشی");
    public WalletBalance balance = new WalletBalance(1_000_000L);
    public final List<Invoice> unpaid = new ArrayList<>();
    public final List<Invoice> payable = new ArrayList<>();
    public final List<CustomerOrder> orders = new ArrayList<>();
    public PaymentCallResult paymentResult = new PaymentCallResult("https://example.test/pay", "{\"redirect_url\":\"https://example.test/pay\"}");
    public RuntimeException paymentError;
    public RuntimeException searchError;
    public RuntimeException unpaidError;
    public JsonNode basket = null;
    /**
     * Opt-in deterministic search slicing for tests that need rows/start pagination.
     * Disabled by default to preserve the existing shared-fixture fake behavior.
     */
    public volatile boolean honorRowsAndStart;
    public volatile Integer searchNextCursor;
    public volatile boolean searchFallback;
    public final List<CursorCall> cursorCalls = Collections.synchronizedList(new ArrayList<>());
    public record CursorCall(String query, int rows, int cursor) {}
    public final Map<Integer, ProductSearchPage> cursorPages = new ConcurrentHashMap<>();
    public final Map<Integer, RuntimeException> cursorErrors = new ConcurrentHashMap<>();
    public volatile CountDownLatch cursorEntered;
    public volatile CountDownLatch cursorRelease;
    public volatile CyclicBarrier cursorBarrier;

    public final List<Long> detailIds = Collections.synchronizedList(new ArrayList<>());
    public final List<String> searchQueries = Collections.synchronizedList(new ArrayList<>());
    public final List<Long> paymentInvoiceIds = Collections.synchronizedList(new ArrayList<>());
    public record SearchCall(String query, int rows, int start) {}
    public final List<SearchCall> searchCalls = Collections.synchronizedList(new ArrayList<>());
    public final Map<SearchCall, RuntimeException> searchErrorsByCall = new ConcurrentHashMap<>();
    public final Map<String, List<Product>> searchResultsByQuery = new ConcurrentHashMap<>();
    public final Map<Long, RuntimeException> detailErrors = new ConcurrentHashMap<>();
    public volatile CountDownLatch searchEntered;
    public volatile CountDownLatch searchRelease;
    public volatile CyclicBarrier searchBarrier;
    public int paymentCalls;
    public int verifyOrderCalls;
    public long detailDelayMs;
    public CyclicBarrier detailBarrier;

    @Override
    public List<Product> searchProducts(String query, int rows, int start) {
        SearchCall call = new SearchCall(query, rows, start);
        searchCalls.add(call);
        calls.add("search:" + query);
        searchQueries.add(query);
        RuntimeException mapped = searchErrorsByCall.get(call);
        if (mapped != null) throw mapped;
        if (searchError != null) throw searchError;
        CountDownLatch entered = searchEntered;
        if (entered != null) entered.countDown();
        CyclicBarrier barrier = searchBarrier;
        if (barrier != null) {
            try {
                barrier.await(3, TimeUnit.SECONDS);
            } catch (Exception e) {
                throw new BasalamException(BasalamException.Kind.TIMEOUT, "search barrier timeout", e);
            }
        }
        CountDownLatch release = searchRelease;
        if (release != null) {
            try {
                if (!release.await(5, TimeUnit.SECONDS)) {
                    throw new BasalamException(BasalamException.Kind.TIMEOUT, "search release timeout");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new BasalamException(BasalamException.Kind.TIMEOUT, "search interrupted", e);
            }
        }
        List<Product> results = searchResultsByQuery.get(query);
        if (results == null) {
            results = searchResults;
        }
        if (honorRowsAndStart) {
            int from = Math.min(Math.max(0, start), results.size());
            int to = Math.min(results.size(), from + Math.max(0, rows));
            results = results.subList(from, to);
        }
        return new ArrayList<>(results);
    }

    @Override
    public ProductSearchPage searchProductsPage(String query, int rows, int start) {
        return searchProductsPage(query, rows, start, CancellationToken.none());
    }

    @Override
    public ProductSearchPage searchProductsPage(String query, int rows, int start,
                                                CancellationToken cancellation) {
        // Call the 3-arg method so test subclasses overriding searchProducts still intercept.
        List<Product> products = searchProducts(query, rows, start);
        return new ProductSearchPage(products, searchNextCursor, searchFallback);
    }

    @Override
    public ProductSearchPage listProductsByCursor(String query, int rows, int cursor) {
        return listProductsByCursor(query, rows, cursor, CancellationToken.none());
    }

    @Override
    public ProductSearchPage listProductsByCursor(String query, int rows, int cursor,
                                                  CancellationToken cancellation) {
        CursorCall call = new CursorCall(query, rows, cursor);
        cursorCalls.add(call);
        calls.add("cursor:" + query + ":" + cursor);
        RuntimeException mapped = cursorErrors.get(cursor);
        if (mapped != null) throw mapped;
        CountDownLatch entered = cursorEntered;
        if (entered != null) entered.countDown();
        CyclicBarrier barrier = cursorBarrier;
        if (barrier != null) {
            try {
                barrier.await(3, TimeUnit.SECONDS);
            } catch (Exception e) {
                throw new BasalamException(BasalamException.Kind.TIMEOUT, "cursor barrier timeout", e);
            }
        }
        CountDownLatch release = cursorRelease;
        if (release != null) {
            try {
                if (!release.await(5, TimeUnit.SECONDS)) {
                    throw new BasalamException(BasalamException.Kind.TIMEOUT, "cursor release timeout");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new BasalamException(BasalamException.Kind.TIMEOUT, "cursor interrupted", e);
            }
        }
        ProductSearchPage page = cursorPages.get(cursor);
        if (page == null) {
            return new ProductSearchPage(List.of(), null, true);
        }
        return new ProductSearchPage(page.products(), page.nextCursor(), true);
    }

    @Override
    public Product getProductDetails(long productId) {
        calls.add("details:" + productId);
        detailIds.add(productId);
        if (detailDelayMs > 0) {
            try { Thread.sleep(detailDelayMs); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }
        if (detailBarrier != null) {
            try {
                detailBarrier.await(3, TimeUnit.SECONDS);
            } catch (Exception e) {
                throw new BasalamException(BasalamException.Kind.TIMEOUT, "barrier timeout (calls were not parallel)", e);
            }
        }
        RuntimeException detailError = detailErrors.get(productId);
        if (detailError != null) throw detailError;
        Product p = details.get(productId);
        if (p == null) {
            for (Product s : searchResults) {
                if (s.id() == productId) return s;
            }
            throw new BasalamException(BasalamException.Kind.PARSE, "no detail fixture for " + productId);
        }
        return p;
    }

    @Override
    public List<Category> listCategories() {
        calls.add("categories");
        return new ArrayList<>(categories);
    }

    @Override
    public ShippingInfo getShippingInfo(long productId) {
        calls.add("shipping:" + productId);
        return shipping.getOrDefault(productId, new ShippingInfo(productId, 10L, List.of(), List.of()));
    }

    @Override
    public UserProfile getMe() {
        calls.add("me");
        return me;
    }

    @Override
    public WalletBalance getWalletBalance(long userId) {
        calls.add("balance:" + userId);
        return balance;
    }

    @Override
    public JsonNode getActiveBasket() {
        calls.add("basket");
        return basket;
    }

    @Override
    public List<Invoice> getUnpaidInvoices() {
        calls.add("unpaid");
        if (unpaidError != null) throw unpaidError;
        return new ArrayList<>(unpaid);
    }

    @Override
    public List<Invoice> getUnpaidInvoice(long invoiceId) {
        calls.add("unpaid:" + invoiceId);
        if (unpaidError != null) throw unpaidError;
        List<Invoice> out = new ArrayList<>();
        for (Invoice inv : unpaid) {
            if (inv.id() == invoiceId) out.add(inv);
        }
        return out;
    }

    @Override
    public List<Invoice> getPayableInvoices() {
        calls.add("payable");
        return new ArrayList<>(payable);
    }

    @Override
    public List<CustomerOrder> getCustomerOrders() {
        calls.add("orders");
        verifyOrderCalls++;
        return new ArrayList<>(orders);
    }

    @Override
    public PaymentCallResult createPayment(long invoiceId, String driver, long amount, String callback) {
        calls.add("pay:" + invoiceId);
        paymentInvoiceIds.add(invoiceId);
        paymentCalls++;
        if (paymentError != null) throw paymentError;
        return paymentResult;
    }
}
