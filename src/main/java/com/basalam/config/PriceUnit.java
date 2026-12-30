package com.basalam.config;

import java.text.NumberFormat;
import java.util.Locale;
import java.util.OptionalLong;

/**
 * Basalam product prices are raw Iranian rial integers. RIAL formatting preserves the raw
 * number and labels it ریال; no Toman conversion is applied when presenting recommendations.
 * The legacy UNKNOWN setting is upgraded to RIAL by AppConfig.
 */
public enum PriceUnit {
    RIAL("ریال", 10),
    TOMAN("تومان", 1),
    UNKNOWN("واحد نامشخص", 0);

    private final String label;
    private final int rialPerToman;

    PriceUnit(String label, int rialPerToman) {
        this.label = label;
        this.rialPerToman = rialPerToman;
    }

    public String label() {
        return label;
    }

    public OptionalLong toToman(long rawAmount) {
        if (this == RIAL) {
            return OptionalLong.of(rawAmount / rialPerToman);
        }
        if (this == TOMAN) {
            return OptionalLong.of(rawAmount);
        }
        return OptionalLong.empty();
    }

    /**
     * Conservative budget check. When the unit is unknown, raw is treated as Toman
     * (never allowing an amount larger than the user's Toman budget).
     */
    public boolean fitsBudget(long rawAmount, Long budgetToman) {
        if (budgetToman == null) {
            return true;
        }
        if (this == RIAL) {
            if (budgetToman > Long.MAX_VALUE / rialPerToman) {
                return true;
            }
            return rawAmount <= budgetToman * rialPerToman;
        }
        // TOMAN or UNKNOWN (conservative: raw treated as Toman).
        return rawAmount <= budgetToman;
    }

    public String format(long rawAmount) {
        NumberFormat fmt = NumberFormat.getIntegerInstance(Locale.US);
        String number = fmt.format(rawAmount);
        if (this == UNKNOWN) {
            return number + " (" + label + ")";
        }
        return number + " " + label;
    }

    public static PriceUnit parse(String value) {
        if (value == null || value.isBlank()) {
            return UNKNOWN;
        }
        return switch (value.trim().toUpperCase(Locale.ROOT)) {
            case "RIAL", "IRR" -> RIAL;
            case "TOMAN", "IRT" -> TOMAN;
            default -> UNKNOWN;
        };
    }
}
