package com.basalam;

import com.basalam.config.PriceUnit;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PriceUnitTest {
    @Test
    void convertsRialToToman() {
        assertEquals(500_000L, PriceUnit.RIAL.toToman(5_000_000L).orElseThrow());
        assertEquals("500,000 ریال", PriceUnit.RIAL.format(500_000L));
    }

    @Test
    void rialBudgetCheck() {
        assertTrue(PriceUnit.RIAL.fitsBudget(5_000_000L, 500_000L));
        assertFalse(PriceUnit.RIAL.fitsBudget(5_000_001L, 500_000L));
    }

    @Test
    void tomanBudgetCheck() {
        assertTrue(PriceUnit.TOMAN.fitsBudget(500_000L, 500_000L));
        assertFalse(PriceUnit.TOMAN.fitsBudget(500_001L, 500_000L));
    }

    @Test
    void unknownUnitIsConservative() {
        assertTrue(PriceUnit.UNKNOWN.toToman(123L).isEmpty());
        assertTrue(PriceUnit.UNKNOWN.fitsBudget(500_000L, 500_000L));
        assertFalse(PriceUnit.UNKNOWN.fitsBudget(5_000_000L, 500_000L));
        assertTrue(PriceUnit.UNKNOWN.format(1_000L).contains("واحد نامشخص"));
    }

    @Test
    void noBudgetAlwaysFits() {
        assertTrue(PriceUnit.TOMAN.fitsBudget(Long.MAX_VALUE, null));
    }

    @Test
    void parsesConfiguredUnit() {
        assertEquals(PriceUnit.RIAL, PriceUnit.parse("rial"));
        assertEquals(PriceUnit.TOMAN, PriceUnit.parse("TOMAN"));
        assertEquals(PriceUnit.UNKNOWN, PriceUnit.parse(""));
        assertEquals(PriceUnit.UNKNOWN, PriceUnit.parse("gold"));
    }
}
