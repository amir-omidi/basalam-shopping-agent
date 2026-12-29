package com.basalam.llm;

public class LlmException extends RuntimeException {
    private final int statusCode;
    private final String errorCode;

    public LlmException(String message) {
        this(0, null, message, null);
    }

    public LlmException(String message, Throwable cause) {
        this(0, null, message, cause);
    }

    public LlmException(int statusCode, String message, Throwable cause) {
        this(statusCode, null, message, cause);
    }

    public LlmException(int statusCode, String errorCode, String message, Throwable cause) {
        super(message, cause);
        this.statusCode = statusCode;
        this.errorCode = errorCode;
    }

    public int statusCode() {
        return statusCode;
    }

    public String errorCode() {
        return errorCode;
    }
}
