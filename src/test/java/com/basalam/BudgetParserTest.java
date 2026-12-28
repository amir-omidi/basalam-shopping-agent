package com.basalam;

import com.basalam.util.BudgetParser;
import org.junit.jupiter.api.Test;

import java.util.OptionalLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BudgetParserTest {
    @Test
    void parsesPersianDigitsWithThousandUnit() {
        assertEquals(OptionalLong.of(500_000),
                BudgetParser.parseToman("خرید هدیه مادر با ۵۰۰ هزار تومان"));
    }

    @Test
    void parsesMillionWord() {
        assertEquals(OptionalLong.of(1_000_000),
                BudgetParser.parseToman("هدیه‌ای برای پدرِ اهل کوه، تا یک میلیون تومان"));
    }

    @Test
    void parsesExampleTeenBudget() {
        assertEquals(OptionalLong.of(150_000),
                BudgetParser.parseToman("کادو زیر ۱۵۰ هزار تومان برای پسر ۱۵ ساله‌ام که مرد عنکبوتی و بتمن دوست دارد"));
    }

    @Test
    void parsesCompoundMillionAndThousand() {
        assertEquals(OptionalLong.of(2_500_000),
                BudgetParser.parseToman("تا ۲ میلیون و ۵۰۰ هزار تومان"));
    }

    @Test
    void parsesCommaSeparatedNumber() {
        assertEquals(OptionalLong.of(500_000),
                BudgetParser.parseToman("بودجه 500,000 تومان"));
    }

    @Test
    void convertsRialToToman() {
        assertEquals(OptionalLong.of(100_000),
                BudgetParser.parseToman("تا 1 میلیون ریال"));
    }

    @Test
    void parsesWordNumber() {
        assertEquals(OptionalLong.of(500_000),
                BudgetParser.parseToman("پانصد هزار تومان"));
    }

    @Test
    void ignoresAgeWithoutCurrencyOrScale() {
        assertEquals(OptionalLong.empty(),
                BudgetParser.parseToman("برای پسر ۱۵ ساله‌ام"));
    }

    @Test
    void ignoresEmptyText() {
        assertTrue(BudgetParser.parseToman("   ").isEmpty());
        assertTrue(BudgetParser.parseToman(null).isEmpty());
    }

    @Test
    void parsesCompoundWithTrailingRial() {
        assertEquals(OptionalLong.of(250_000),
                BudgetParser.parseToman("۲ میلیون و ۵۰۰ هزار ریال"));
    }
}
