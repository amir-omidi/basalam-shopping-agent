package com.basalam.basalam;

public class BasalamException extends RuntimeException {
    public enum Kind { NETWORK, TIMEOUT, HTTP, AUTH, FORBIDDEN, PARSE, NOT_ALLOWED, CONFIG }

    private final Kind kind;
    private final int statusCode;

    public BasalamException(Kind kind, String message) {
        this(kind, 0, message, null);
    }

    public BasalamException(Kind kind, String message, Throwable cause) {
        this(kind, 0, message, cause);
    }

    public BasalamException(Kind kind, int statusCode, String message) {
        this(kind, statusCode, message, null);
    }

    public BasalamException(Kind kind, int statusCode, String message, Throwable cause) {
        super(message, cause);
        this.kind = kind;
        this.statusCode = statusCode;
    }

    public Kind kind() {
        return kind;
    }

    public int statusCode() {
        return statusCode;
    }
}
