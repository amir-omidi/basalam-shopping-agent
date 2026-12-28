package com.basalam.checkout;

import com.basalam.model.Invoice;
import com.basalam.model.Product;
import com.basalam.model.WalletBalance;

public interface CheckoutGateway {
    boolean isMock();

    CheckoutStart beginCheckout(Product product);

    Invoice loadInvoiceForProduct(Product product);

    WalletBalance loadWalletBalance();

    /**
     * Performs the payment write (if any). Implementations must never retry automatically.
     */
    PaymentResult pay(Invoice invoice, Product product);

    /**
     * Reads Basalam state to confirm payment. Must return true only when a read confirms it.
     * notBeforeMs is the time the payment attempt started; orders paid before it are not accepted.
     */
    boolean verifyPaid(Invoice invoice, Product product, long notBeforeMs);
}
