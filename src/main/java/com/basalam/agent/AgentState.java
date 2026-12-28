package com.basalam.agent;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

public enum AgentState {
    UNDERSTAND,
    SEARCH_LOOP,
    PRESENT,
    SELECTED,
    CHECKOUT,
    CONFIRM_PAYMENT,
    PAY,
    VERIFY,
    DONE,
    FAILED;

    private static final Map<AgentState, Set<AgentState>> ALLOWED = Map.of(
            UNDERSTAND, EnumSet.of(UNDERSTAND, SEARCH_LOOP, PRESENT, FAILED),
            SEARCH_LOOP, EnumSet.of(SEARCH_LOOP, UNDERSTAND, PRESENT, FAILED),
            PRESENT, EnumSet.of(PRESENT, SELECTED, FAILED),
            SELECTED, EnumSet.of(CHECKOUT, FAILED),
            CHECKOUT, EnumSet.of(CHECKOUT, CONFIRM_PAYMENT, FAILED),
            CONFIRM_PAYMENT, EnumSet.of(CONFIRM_PAYMENT, CHECKOUT, PAY, FAILED),
            PAY, EnumSet.of(PAY, VERIFY, FAILED),
            VERIFY, EnumSet.of(VERIFY, DONE, FAILED),
            DONE, EnumSet.noneOf(AgentState.class),
            FAILED, EnumSet.noneOf(AgentState.class)
    );

    public boolean canTransitionTo(AgentState next) {
        return ALLOWED.getOrDefault(this, Set.of()).contains(next);
    }
}
