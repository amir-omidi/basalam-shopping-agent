package com.basalam.support;

import com.basalam.checkout.CheckoutGateway;
import com.basalam.checkout.CheckoutStart;
import com.basalam.checkout.PaymentResult;
import com.basalam.model.Invoice;
import com.basalam.model.InvoiceItem;
import com.basalam.model.Product;
import com.basalam.model.WalletBalance;

import java.util.List;
import java.util.function.Supplier;

/**
 * Configurable fake CheckoutGateway to test guards and payment state transitions.
 */
public class RecordingGateway implements CheckoutGateway {
    private final boolean mock;
    public Supplier<Invoice> invoiceSupplier;
    public WalletBalance balance = new WalletBalance(2_000_000L);
    public PaymentResult payResult = PaymentResult.success("پرداخت آزمایشی موفق");
    public RuntimeException payError;
    public boolean verifyResult = true;
    public int beginCalls;
    public int loadInvoiceCalls;
    public int balanceCalls;
    public int payCalls;
    public int verifyCalls;
    public Runnable onPay;
    public Runnable onVerify;

    public RecordingGateway(boolean mock) {
        this.mock = mock;
    }

    public static Invoice invoiceFor(Product product, long invoiceId) {
        return new Invoice(invoiceId, product.price(), List.of(new InvoiceItem(product.id(), product.title(), 1, product.price())),
                "آدرس آزمایشی", null, "unpaid");
    }

    @Override
    public boolean isMock() {
        return mock;
    }

    @Override
    public CheckoutStart beginCheckout(Product product) {
        beginCalls++;
        return new CheckoutStart("دستور خرید آزمایشی", product.productUrl());
    }

    @Override
    public Invoice loadInvoiceForProduct(Product product) {
        loadInvoiceCalls++;
        if (invoiceSupplier != null) {
            return invoiceSupplier.get();
        }
        return invoiceFor(product, 7001L);
    }

    @Override
    public WalletBalance loadWalletBalance() {
        balanceCalls++;
        return balance;
    }

    @Override
    public PaymentResult pay(Invoice invoice, Product product) {
        payCalls++;
        if (onPay != null) onPay.run();
        if (payError != null) throw payError;
        return payResult;
    }

    @Override
    public boolean verifyPaid(Invoice invoice, Product product, long notBeforeMs) {
        verifyCalls++;
        if (onVerify != null) onVerify.run();
        return verifyResult;
    }
}
