package com.basalam.llm;

public class LlmException extends RuntimeException {
    private final int statusCode;

    public LlmException(String message) {
        this(0, message, null);
    }

    public LlmException(String message, Throwable cause) {
        this(0, message, cause);
    }

    public LlmException(int statusCode, String message, Throwable cause) {
        super(message, cause);
        this.statusCode = statusCode;
    }

    public int statusCode() {
        return statusCode;
    }
}
