package com.basalam.util;

import java.util.HashMap;
import java.util.Map;
import java.util.OptionalLong;

/**
 * Extracts a budget in Toman from Persian/English user text.
 * It never sends numbers to the LLM for budget enforcement.
 */
public final class BudgetParser {
    private static final Map<String, Long> NUMBER_WORDS = new HashMap<>();

    static {
        NUMBER_WORDS.put("صفر", 0L);
        NUMBER_WORDS.put("یک", 1L);
        NUMBER_WORDS.put("دو", 2L);
        NUMBER_WORDS.put("سه", 3L);
        NUMBER_WORDS.put("چهار", 4L);
        NUMBER_WORDS.put("پنج", 5L);
        NUMBER_WORDS.put("شش", 6L);
        NUMBER_WORDS.put("هفت", 7L);
        NUMBER_WORDS.put("هشت", 8L);
        NUMBER_WORDS.put("نه", 9L);
        NUMBER_WORDS.put("ده", 10L);
        NUMBER_WORDS.put("یازده", 11L);
        NUMBER_WORDS.put("دوازده", 12L);
        NUMBER_WORDS.put("سیزده", 13L);
        NUMBER_WORDS.put("چهارده", 14L);
        NUMBER_WORDS.put("پانزده", 15L);
        NUMBER_WORDS.put("شانزده", 16L);
        NUMBER_WORDS.put("هفده", 17L);
        NUMBER_WORDS.put("هجده", 18L);
        NUMBER_WORDS.put("نوزده", 19L);
        NUMBER_WORDS.put("بیست", 20L);
        NUMBER_WORDS.put("سی", 30L);
        NUMBER_WORDS.put("چهل", 40L);
        NUMBER_WORDS.put("پنجاه", 50L);
        NUMBER_WORDS.put("شصت", 60L);
        NUMBER_WORDS.put("هفتاد", 70L);
        NUMBER_WORDS.put("هشتاد", 80L);
        NUMBER_WORDS.put("نود", 90L);
        NUMBER_WORDS.put("صد", 100L);
        NUMBER_WORDS.put("یکصد", 100L);
        NUMBER_WORDS.put("دویست", 200L);
        NUMBER_WORDS.put("سیصد", 300L);
        NUMBER_WORDS.put("چهارصد", 400L);
        NUMBER_WORDS.put("پانصد", 500L);
        NUMBER_WORDS.put("ششصد", 600L);
        NUMBER_WORDS.put("هفتصد", 700L);
        NUMBER_WORDS.put("هشتصد", 800L);
        NUMBER_WORDS.put("نهصد", 900L);
    }

    private BudgetParser() {}

    public static OptionalLong parseToman(String text) {
        if (text == null || text.isBlank()) {
            return OptionalLong.empty();
        }
        String normalized = normalize(text);
        String[] rawTokens = normalized.split("\\s+");
        java.util.List<String> tokens = new java.util.ArrayList<>();
        for (String t : rawTokens) {
            String cleaned = t.replaceAll("^[\\p{Punct}،؛؟»«:()\\[\\]{}]+|[\\p{Punct}،؛؟»«:()\\[\\]{}]+$", "");
            if (!cleaned.isEmpty()) {
                tokens.add(cleaned);
            }
        }
        long best = -1;
        for (int i = 0; i < tokens.size(); i++) {
            ParseAmount parsed = parseAt(tokens, i);
            if (parsed == null) {
                continue;
            }
            boolean hasScaleOrCurrency = parsed.hasScale || parsed.hasCurrency;
            if (!hasScaleOrCurrency) {
                continue;
            }
            long toman = parsed.unitRial ? Math.max(0, parsed.amount / 10) : parsed.amount;
            if (toman > best) {
                best = toman;
            }
            i = Math.max(i, parsed.endIndex - 1);
        }
        return best < 0 ? OptionalLong.empty() : OptionalLong.of(best);
    }

    private static ParseAmount parseAt(java.util.List<String> tokens, int start) {
        int i = start;
        Long first = numberValue(tokens.get(i));
        if (first == null) {
            return null;
        }
        i++;
        boolean hasScale = false;
        boolean hasCurrency = false;
        boolean unitRial = false;
        long total = 0;
        long current = first;

        // First segment.
        Segment segment = consumeScaleAndCurrency(tokens, i, current);
        if (segment.scaleFound) {
            hasScale = true;
        }
        if (segment.currencyFound) {
            hasCurrency = true;
            unitRial = segment.unitRial;
        }
        total += segment.value;
        i = segment.nextIndex;

        // Optional "و" joining another amount segment, e.g. "یک میلیون و پانصد هزار تومان".
        while (i < tokens.size() && (tokens.get(i).equals("و") || tokens.get(i).equals("واحد"))) {
            int j = i + 1;
            if (j >= tokens.size()) {
                break;
            }
            Long nextNumber = numberValue(tokens.get(j));
            if (nextNumber == null) {
                break;
            }
            Segment next = consumeScaleAndCurrency(tokens, j + 1, nextNumber);
            if (next.currencyFound) {
                hasCurrency = true;
                unitRial = next.unitRial;
            }
            if (next.scaleFound) {
                hasScale = true;
            }
            total += next.value;
            i = next.nextIndex;
        }

        if (i < tokens.size()) {
            String unit = tokens.get(i);
            if (unit.equals("تومان") || unit.equals("تومن")) {
                hasCurrency = true;
                i++;
            } else if (unit.equals("ریال")) {
                hasCurrency = true;
                unitRial = true;
                i++;
            }
        }

        if (!hasScale && !hasCurrency) {
            return null;
        }
        return new ParseAmount(total, hasScale, hasCurrency, unitRial, i);
    }

    private static Segment consumeScaleAndCurrency(java.util.List<String> tokens, int index, long number) {
        long value = number;
        boolean scaleFound = false;
        int i = index;
        if (i < tokens.size()) {
            Long multiplier = scaleValue(tokens.get(i));
            if (multiplier != null) {
                value = Math.multiplyExact(value, multiplier);
                scaleFound = true;
                i++;
            }
        }
        boolean currencyFound = false;
        boolean unitRial = false;
        if (i < tokens.size()) {
            String unit = tokens.get(i);
            if (unit.equals("تومان") || unit.equals("تومن")) {
                currencyFound = true;
                i++;
            } else if (unit.equals("ریال")) {
                currencyFound = true;
                unitRial = true;
                i++;
            }
        }
        return new Segment(value, scaleFound, currencyFound, unitRial, i);
    }

    private static Long scaleValue(String token) {
        return switch (token) {
            case "هزار" -> 1_000L;
            case "میلیون" -> 1_000_000L;
            case "میلیارد" -> 1_000_000_000L;
            default -> null;
        };
    }

    private static Long numberValue(String token) {
        Long word = NUMBER_WORDS.get(token);
        if (word != null) {
            return word;
        }
        if (token.matches("\\d+(\\.\\d+)?")) {
            try {
                return Math.round(Double.parseDouble(token));
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private static String normalize(String text) {
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= '۰' && c <= '۹') {
                out.append((char) ('0' + (c - '۰')));
            } else if (c >= '٠' && c <= '٩') {
                out.append((char) ('0' + (c - '٠')));
            } else if (c == 'ي' || c == 'ى') {
                out.append('ی');
            } else if (c == 'ك') {
                out.append('ک');
            } else if (c == '٬' || c == ',' || c == '٬') {
                // drop thousands separators
            } else if (c == '٫') {
                out.append('.');
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    private record ParseAmount(long amount, boolean hasScale, boolean hasCurrency, boolean unitRial, int endIndex) {}
    private record Segment(long value, boolean scaleFound, boolean currencyFound, boolean unitRial, int nextIndex) {}
}
