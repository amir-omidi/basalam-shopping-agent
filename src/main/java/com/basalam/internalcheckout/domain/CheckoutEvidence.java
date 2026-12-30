package com.basalam.internalcheckout.domain;

import com.fasterxml.jackson.annotation.JsonValue;

public enum CheckoutEvidence {
    VERIFIED_FACT("VERIFIED FACT"),
    SOURCE_OBSERVED("SOURCE OBSERVATION"),
    MOCK_TESTED("MOCK TESTED"),
    LIVE_READ_ONLY_VERIFIED("LIVE READ-ONLY VERIFIED"),
    INFERENCE("INFERENCE"),
    UNVERIFIED("UNVERIFIED"),
    BLOCKED("BLOCKED");

    private final String label;

    CheckoutEvidence(String label) {
        this.label = label;
    }

    @JsonValue
    public String label() {
        return label;
    }

    @Override
    public String toString() {
        return label;
    }
}
