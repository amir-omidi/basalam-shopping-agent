package com.basalam.checkout;

import com.basalam.basalam.ProductUrl;
import com.basalam.model.Invoice;
import com.basalam.model.InvoiceItem;
import com.basalam.model.Product;
import com.basalam.model.WalletBalance;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Demo checkout: simulates cart, order and wallet payment with zero write API calls.
 */
public class MockCheckoutGateway implements CheckoutGateway {
    private static final long SIMULATED_WALLET_BALANCE = 1_000_000_000L;
    private final AtomicLong simulatedInvoiceIds = new AtomicLong(900_000L);

    @Override
    public boolean isMock() {
        return true;
    }

    @Override
    public CheckoutStart beginCheckout(Product product) {
        String link = ProductUrl.validateOrNull(product.productUrl());
        String instructions = "حالت نمایشی فعال است. محصول انتخاب شد و سبد خرید، سفارش و پرداخت کیف پول به‌صورت شبیه‌سازی‌شده انجام می‌شود؛ هیچ درخواست نوشتنی به باسلام ارسال نمی‌شود.";
        return new CheckoutStart(instructions, link);
    }

    @Override
    public Invoice loadInvoiceForProduct(Product product) {
        long invoiceId = simulatedInvoiceIds.incrementAndGet();
        InvoiceItem item = new InvoiceItem(product.id(), product.title(), 1, product.price());
        return new Invoice(
                invoiceId,
                product.price(),
                List.of(item),
                "آدرس نمایشی (حالت نمایشی)",
                null,
                "payable"
        );
    }

    @Override
    public WalletBalance loadWalletBalance() {
        return new WalletBalance(SIMULATED_WALLET_BALANCE);
    }

    @Override
    public PaymentResult pay(Invoice invoice, Product product) {
        return PaymentResult.success("پرداخت نمایشی با موفقیت شبیه‌سازی شد.");
    }

    @Override
    public boolean verifyPaid(Invoice invoice, Product product, long notBeforeMs) {
        return true;
    }
}
