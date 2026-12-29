package com.basalam;

import com.basalam.config.AppConfig;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BasalamAuthConfigTest {
    private static final String ACCESS = "fake-access-token-not-real";
    private static final String LEGACY = "fake-legacy-token-not-real";
    private static final String REFRESH = "fake-refresh-token-not-real";

    @Test
    void canonicalAccessTokenIsLoadedAndTrimmed() {
        AppConfig config = AppConfig.fromEnv(Map.of(
                "BASALAM_ACCESS_TOKEN", "  " + ACCESS + "  "
        ));

        assertEquals(ACCESS, config.basalamToken);
        assertTrue(config.basalamTokenConfigured());
        assertTrue(config.basalamConfigWarnings().isEmpty());
        assertFalse(config.toString().contains(ACCESS));
    }

    @Test
    void legacyTokenIsUsedAsFallbackWhenCanonicalIsMissing() {
        AppConfig config = AppConfig.fromEnv(Map.of("BASALAM_TOKEN", LEGACY));

        assertEquals(LEGACY, config.basalamToken);
        assertTrue(config.basalamTokenConfigured());
        List<String> warnings = config.basalamConfigWarnings();
        assertTrue(warnings.stream().anyMatch(w -> w.contains("BASALAM_TOKEN") && w.contains("BASALAM_ACCESS_TOKEN")));
        assertFalse(String.join(" ", warnings).contains(LEGACY));
    }

    @Test
    void canonicalTokenTakesPrecedenceWhenBothAreConfigured() {
        Map<String, String> vars = new LinkedHashMap<>();
        vars.put("BASALAM_ACCESS_TOKEN", ACCESS);
        vars.put("BASALAM_TOKEN", LEGACY);
        AppConfig config = AppConfig.fromEnv(vars);

        assertEquals(ACCESS, config.basalamToken);
        assertTrue(config.basalamConfigWarnings().stream()
                .anyMatch(w -> w.contains("BASALAM_TOKEN") && w.contains("ignored") && w.contains("precedence")));
        String rendered = config.toString() + " " + String.join(" ", config.basalamConfigWarnings());
        assertFalse(rendered.contains(ACCESS));
        assertFalse(rendered.contains(LEGACY));
    }

    @Test
    void missingAndBlankCredentialsProduceBlankToken() {
        AppConfig missing = AppConfig.fromEnv(Map.of());
        assertFalse(missing.basalamTokenConfigured());
        assertEquals("", missing.basalamToken);

        AppConfig blank = AppConfig.fromEnv(Map.of(
                "BASALAM_ACCESS_TOKEN", "   ",
                "BASALAM_TOKEN", "\t"
        ));
        assertFalse(blank.basalamTokenConfigured());
        assertEquals("", blank.basalamToken);

        AppConfig blankCanonicalWithLegacy = AppConfig.fromEnv(Map.of(
                "BASALAM_ACCESS_TOKEN", "   ",
                "BASALAM_TOKEN", LEGACY
        ));
        assertEquals(LEGACY, blankCanonicalWithLegacy.basalamToken);
    }

    @Test
    void refreshTokenIsLoadedButNotRenderedOrLeakedInWarnings() {
        AppConfig config = AppConfig.fromEnv(Map.of(
                "BASALAM_ACCESS_TOKEN", ACCESS,
                "BASALAM_REFRESH_TOKEN", REFRESH
        ));

        assertEquals(REFRESH, config.basalamRefreshToken);
        String rendered = config.toString() + " " + String.join(" ", config.basalamConfigWarnings());
        assertFalse(rendered.contains(ACCESS));
        assertFalse(rendered.contains(REFRESH));
        assertTrue(config.toString().contains("basalamToken=[REDACTED]"));
        assertTrue(config.basalamConfigWarnings().stream()
                .anyMatch(w -> w.contains("BASALAM_REFRESH_TOKEN") && w.contains("unused")));
    }
}
