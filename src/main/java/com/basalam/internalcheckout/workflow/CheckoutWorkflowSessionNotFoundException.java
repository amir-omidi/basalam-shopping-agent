package com.basalam.internalcheckout.workflow;

/**
 * Raised when a purchase investigation session id is unknown or expired.
 */
public final class CheckoutWorkflowSessionNotFoundException extends RuntimeException {
    public CheckoutWorkflowSessionNotFoundException(String sessionId) {
        super("جلسهٔ بررسی خرید پیدا نشد یا منقضی شده است: " + sessionId);
    }
}
