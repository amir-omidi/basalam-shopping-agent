package com.basalam.checkout;

public record PaymentResult(Status status, String redirectUrl, String message) {
    public enum Status { SUCCESS, PENDING_REDIRECT, FAILED, UNKNOWN }

    public static PaymentResult success(String message) {
        return new PaymentResult(Status.SUCCESS, null, message);
    }

    public static PaymentResult redirect(String url, String message) {
        return new PaymentResult(Status.PENDING_REDIRECT, url, message);
    }

    public static PaymentResult failed(String message) {
        return new PaymentResult(Status.FAILED, null, message);
    }

    public static PaymentResult unknown(String message) {
        return new PaymentResult(Status.UNKNOWN, null, message);
    }
}
