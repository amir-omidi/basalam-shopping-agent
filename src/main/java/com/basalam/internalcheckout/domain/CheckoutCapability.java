package com.basalam.internalcheckout.domain;

import java.util.List;

public record CheckoutCapability(
        String operation,
        String category,
        String stage,
        boolean builderSupported,
        boolean mockSupported,
        boolean liveReadOnlySupported,
        boolean liveStateChangingSupported,
        String evidence,
        String implementationStatus,
        String testStatus,
        List<String> limitations) {
}
