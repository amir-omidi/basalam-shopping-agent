package com.basalam;

import com.basalam.basalam.BasalamException;
import com.basalam.checkout.CheckoutException;
import com.basalam.checkout.ManualCheckoutGateway;
import com.basalam.checkout.PaymentResult;
import com.basalam.config.AppConfig;
import com.basalam.config.PriceUnit;
import com.basalam.model.CustomerOrder;
import com.basalam.model.Invoice;
import com.basalam.model.InvoiceItem;
import com.basalam.model.PaymentCallResult;
import com.basalam.model.Product;
import com.basalam.support.FakeBasalamApi;
import com.basalam.support.TestData;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ManualCheckoutGatewayTest {
    private Product product() {
        return TestData.product(55L, "هدیه", 300_000L);
    }

    private Invoice invoice(long id, long amount) {
        return new Invoice(id, amount, List.of(new InvoiceItem(55L, "هدیه", 1, amount)),
                "آدرس گیرنده", 25_000L, "unpaid");
    }

    @Test
    void matchesUnpaidInvoiceToChosenProductAndLoadsWallet() {
        AppConfig config = TestData.config().checkoutMode("manual").priceUnit(PriceUnit.TOMAN).build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.balance = new com.basalam.model.WalletBalance(2_000_000L);
        api.unpaid.add(invoice(9001L, 325_000L));
        api.unpaid.add(new Invoice(9002L, 400_000L,
                List.of(new InvoiceItem(99L, "چیز دیگر", 1, 400_000L)),
                "آدرس گیرنده", null, "unpaid"));
        ManualCheckoutGateway gateway = new ManualCheckoutGateway(api, config);

        Invoice matched = gateway.loadInvoiceForProduct(product());
        assertEquals(9001L, matched.id());
        assertEquals(325_000L, matched.amount());
        assertTrue(matched.matchesProduct(55L));
        assertTrue(matched.items().stream().anyMatch(i -> i.title().equals("هدیه")));

        assertEquals(2_000_000L, gateway.loadWalletBalance().rawAmount());
        assertTrue(api.calls.contains("me"));
        assertTrue(api.calls.contains("balance:4242"));
        assertFalse(gateway.isMock());
    }

    @Test
    void throwsReadableCheckoutErrorWhenInvoiceMissingOrUnreadable() {
        AppConfig config = TestData.config().checkoutMode("manual").build();
        FakeBasalamApi api = new FakeBasalamApi();
        ManualCheckoutGateway gateway = new ManualCheckoutGateway(api, config);

        CheckoutException missing = assertThrows(CheckoutException.class, () -> gateway.loadInvoiceForProduct(product()));
        assertTrue(missing.getMessage().contains("فاکتور"));

        api.unpaidError = new BasalamException(BasalamException.Kind.PARSE, "empty invoice shape");
        CheckoutException parse = assertThrows(CheckoutException.class, () -> gateway.loadInvoiceForProduct(product()));
        assertTrue(parse.getMessage().contains("خواندن فاکتور"));
    }

    @Test
    void verifyPaidRequiresReadConfirmationForThisInvoiceAndProduct() {
        AppConfig config = TestData.config().checkoutMode("manual").build();
        FakeBasalamApi api = new FakeBasalamApi();
        Invoice inv = invoice(9001L, 325_000L);
        api.unpaid.add(inv);
        ManualCheckoutGateway gateway = new ManualCheckoutGateway(api, config);
        long attemptStart = System.currentTimeMillis();

        assertFalse(gateway.verifyPaid(inv, product(), attemptStart));

        api.unpaid.clear();
        api.payable.add(inv);
        assertFalse(gateway.verifyPaid(inv, product(), attemptStart));

        api.payable.clear();
        api.orders.add(new CustomerOrder(1L, 325_000L, Instant.now().toString(), List.of(55L)));
        assertTrue(gateway.verifyPaid(inv, product(), attemptStart));

        // An old paid order for the same product/amount must not confirm a new payment.
        api.orders.clear();
        api.orders.add(new CustomerOrder(2L, 325_000L,
                Instant.now().minusSeconds(3600).toString(), List.of(55L)));
        assertFalse(gateway.verifyPaid(inv, product(), attemptStart));

        // Different amount or product is not accepted.
        api.orders.clear();
        api.orders.add(new CustomerOrder(3L, 999_000L, Instant.now().toString(), List.of(55L)));
        assertFalse(gateway.verifyPaid(inv, product(), attemptStart));
        api.orders.clear();
        api.orders.add(new CustomerOrder(4L, 325_000L, Instant.now().toString(), List.of(56L)));
        assertFalse(gateway.verifyPaid(inv, product(), attemptStart));
    }

    @Test
    void verifyPaidFailsClosedOnApiErrors() {
        AppConfig config = TestData.config().checkoutMode("manual").build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.unpaidError = new BasalamException(BasalamException.Kind.TIMEOUT, "timeout");
        ManualCheckoutGateway gateway = new ManualCheckoutGateway(api, config);
        assertFalse(gateway.verifyPaid(invoice(9001L, 325_000L), product(), System.currentTimeMillis()));
    }

    @Test
    void payIsFailClosedWhenRealPaymentNotReady() {
        AppConfig config = TestData.config().checkoutMode("manual").enableRealPayment(false).build();
        FakeBasalamApi api = new FakeBasalamApi();
        ManualCheckoutGateway gateway = new ManualCheckoutGateway(api, config);
        PaymentResult result = gateway.pay(invoice(9001L, 325_000L), product());
        assertEquals(PaymentResult.Status.FAILED, result.status());
        assertTrue(result.message().contains("ENABLE_REAL_PAYMENT"));
        assertEquals(0, api.paymentCalls);
    }

    @Test
    void payUsesConfiguredDriverCallbackAmountAndNeverRetries() {
        AppConfig config = TestData.config().checkoutMode("manual")
                .enableRealPayment(true)
                .maxPaymentAmountToman(1_000_000)
                .payDriver("gateway")
                .paymentCallback("https://example.test/cb")
                .priceUnit(PriceUnit.TOMAN)
                .build();
        FakeBasalamApi api = new FakeBasalamApi();
        api.paymentResult = new PaymentCallResult("https://pay.example.test/1", "{}");
        ManualCheckoutGateway gateway = new ManualCheckoutGateway(api, config);
        Invoice inv = invoice(9001L, 325_000L);

        PaymentResult redirect = gateway.pay(inv, product());
        assertEquals(PaymentResult.Status.PENDING_REDIRECT, redirect.status());
        assertEquals("https://pay.example.test/1", redirect.redirectUrl());
        assertEquals(1, api.paymentCalls);
        assertEquals(9001L, api.paymentInvoiceIds.get(0));

        api.paymentError = new BasalamException(BasalamException.Kind.TIMEOUT, "timeout");
        PaymentResult timeout = gateway.pay(inv, product());
        assertEquals(PaymentResult.Status.UNKNOWN, timeout.status());
        assertEquals(2, api.paymentCalls); // one call per explicit invocation; no internal retry

        api.paymentError = new BasalamException(BasalamException.Kind.HTTP, 500, "server error");
        PaymentResult failed = gateway.pay(inv, product());
        assertEquals(PaymentResult.Status.FAILED, failed.status());
        assertEquals(3, api.paymentCalls);
    }
}
