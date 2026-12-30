package com.basalam.internalcheckout.domain;

import java.util.Locale;

public enum CheckoutExecutionMode {
    MOCK("mock"),
    LIVE_READ_ONLY("live-read-only"),
    LIVE_STATE_CHANGING("live-state-changing");

    private final String wireName;

    CheckoutExecutionMode(String wireName) {
        this.wireName = wireName;
    }

    public String wireName() {
        return wireName;
    }

    public static CheckoutExecutionMode parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return MOCK;
        }
        String value = raw.trim().toLowerCase(Locale.ROOT);
        for (CheckoutExecutionMode mode : values()) {
            if (mode.wireName.equals(value)) {
                return mode;
            }
        }
        throw new IllegalArgumentException("Unknown execution mode: " + raw);
    }
}
