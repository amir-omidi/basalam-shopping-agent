package com.basalam.config;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * All configuration comes from environment variables (with optional .env file values).
 * Secret values are never logged.
 */
public final class AppConfig {
    public static final String DEFAULT_LLM_PROVIDER = "freemodel";
    public static final String FREEMODEL_PROVIDER = "freemodel";
    public static final String FREEMODEL_DEFAULT_BASE_URL = "https://freemodel.in/v1";
    public static final String FREEMODEL_DEFAULT_MODEL = "glm-5.3-flash";
    public static final int DEFAULT_MAX_TOOL_CALLS_PER_ROUND = 8;
    public static final int DEFAULT_MAX_CONCURRENT_TOOL_EXECUTIONS = 5;
    public static final int DEFAULT_TOOL_EXECUTION_QUEUE_CAPACITY = 8;

    public final String basalamBaseUrl;
    public final String basalamToken;
    public final String basalamRefreshToken;
    private final boolean basalamCanonicalTokenConfigured;
    private final boolean basalamLegacyTokenConfigured;
    public final String llmProvider;
    public final String llmBaseUrl;
    public final String llmApiKey;
    public final String llmModel;
    public final boolean enableRealPayment;
    public final long maxPaymentAmountToman;
    public final PriceUnit priceUnit;
    public final String checkoutMode;
    public final String payDriver;
    public final String paymentCallback;
    public final int port;
    public final int maxLlmRounds;
    public final int maxUniqueProducts;
    public final int compactRecordsLimit;
    public final int maxDetailFetches;
    public final int maxRecommendations;
    public final int maxToolCallsPerRound;
    public final int maxConcurrentToolExecutions;
    public final int toolExecutionQueueCapacity;
    public final long softDeadlineMs;
    public final long hardDeadlineMs;
    public final long llmTimeoutMs;
    public final int httpConnectTimeoutMs;
    public final int httpRequestTimeoutMs;
    public final int httpMaxRetries;
    public final Path paymentLogPath;

    private AppConfig(Builder b) {
        this.basalamBaseUrl = stripTrailingSlash(b.basalamBaseUrl);
        this.basalamToken = trimToEmpty(b.basalamToken);
        this.basalamRefreshToken = trimToEmpty(b.basalamRefreshToken);
        this.basalamCanonicalTokenConfigured = b.basalamCanonicalTokenConfigured;
        this.basalamLegacyTokenConfigured = b.basalamLegacyTokenConfigured;
        this.llmProvider = normalizeProvider(b.llmProvider);
        this.llmBaseUrl = stripTrailingSlash(b.llmBaseUrl);
        this.llmApiKey = b.llmApiKey;
        this.llmModel = b.llmModel == null ? "" : b.llmModel.trim();
        this.enableRealPayment = b.enableRealPayment;
        this.maxPaymentAmountToman = b.maxPaymentAmountToman;
        this.priceUnit = b.priceUnit;
        this.checkoutMode = b.checkoutMode;
        this.payDriver = b.payDriver;
        this.paymentCallback = b.paymentCallback;
        this.port = b.port;
        this.maxLlmRounds = b.maxLlmRounds;
        this.maxUniqueProducts = b.maxUniqueProducts;
        this.compactRecordsLimit = b.compactRecordsLimit;
        this.maxDetailFetches = b.maxDetailFetches;
        this.maxRecommendations = b.maxRecommendations;
        this.maxToolCallsPerRound = validatePositive("MAX_TOOL_CALLS_PER_ROUND", b.maxToolCallsPerRound);
        this.maxConcurrentToolExecutions = validatePositive(
                "MAX_CONCURRENT_TOOL_EXECUTIONS", b.maxConcurrentToolExecutions);
        this.toolExecutionQueueCapacity = validatePositive(
                "TOOL_EXECUTION_QUEUE_CAPACITY", b.toolExecutionQueueCapacity);
        this.softDeadlineMs = b.softDeadlineMs;
        this.hardDeadlineMs = b.hardDeadlineMs;
        this.llmTimeoutMs = b.llmTimeoutMs;
        this.httpConnectTimeoutMs = b.httpConnectTimeoutMs;
        this.httpRequestTimeoutMs = b.httpRequestTimeoutMs;
        this.httpMaxRetries = b.httpMaxRetries;
        this.paymentLogPath = Path.of(b.paymentLogPath);
    }

    public static AppConfig fromEnv() {
        Map<String, String> values = new LinkedHashMap<>(DotEnv.load(Path.of(".env")));
        // Real environment variables win over .env values.
        values.putAll(System.getenv());
        return fromEnv(values);
    }

    /**
     * Builds configuration from an explicit variable map. Useful for tests and provider selection.
     */
    public static AppConfig fromEnv(Map<String, String> env) {
        Map<String, String> vars = env == null ? Map.of() : env;
        String provider = normalizeProvider(value(vars, "LLM_PROVIDER", DEFAULT_LLM_PROVIDER));

        String llmBaseUrl;
        String llmApiKey;
        String llmModel;
        if (FREEMODEL_PROVIDER.equals(provider)) {
            llmBaseUrl = valueOrDefault(vars, "FREEMODEL_BASE_URL", FREEMODEL_DEFAULT_BASE_URL);
            llmApiKey = value(vars, "FREEMODEL_API_KEY", "").trim();
            llmModel = valueOrDefault(vars, "FREEMODEL_MODEL", FREEMODEL_DEFAULT_MODEL);
        } else {
            // Other OpenAI-compatible providers remain possible through configuration.
            llmBaseUrl = value(vars, "LLM_BASE_URL", "");
            llmApiKey = value(vars, "LLM_API_KEY", "").trim();
            llmModel = value(vars, "LLM_MODEL", "");
        }

        String basalamAccessToken = value(vars, "BASALAM_ACCESS_TOKEN", "");
        String basalamLegacyToken = value(vars, "BASALAM_TOKEN", "");
        boolean basalamCanonicalTokenConfigured = !basalamAccessToken.isBlank();
        boolean basalamLegacyTokenConfigured = !basalamLegacyToken.isBlank();
        // The canonical variable wins; the legacy variable is only a fallback.
        String basalamToken = basalamCanonicalTokenConfigured ? basalamAccessToken : basalamLegacyToken;

        return new Builder()
                .basalamBaseUrl(value(vars, "BASALAM_BASE_URL", "https://openapi.basalam.com"))
                .basalamToken(basalamToken)
                .basalamRefreshToken(value(vars, "BASALAM_REFRESH_TOKEN", ""))
                .basalamCanonicalTokenConfigured(basalamCanonicalTokenConfigured)
                .basalamLegacyTokenConfigured(basalamLegacyTokenConfigured)
                .llmProvider(provider)
                .llmBaseUrl(llmBaseUrl)
                .llmApiKey(llmApiKey)
                .llmModel(llmModel)
                .enableRealPayment(boolEnv(vars, "ENABLE_REAL_PAYMENT", false))
                .maxPaymentAmountToman(longEnv(vars, "MAX_PAYMENT_AMOUNT", 0))
                .priceUnit(effectivePriceUnit(value(vars, "BASALAM_PRICE_UNIT", "RIAL")))
                .checkoutMode(value(vars, "CHECKOUT_MODE", "manual").trim().toLowerCase(Locale.ROOT))
                .payDriver(value(vars, "BASALAM_PAY_DRIVER", "").trim())
                .paymentCallback(value(vars, "BASALAM_PAYMENT_CALLBACK", "").trim())
                .port(intEnv(vars, "PORT", 8080))
                .maxLlmRounds(intEnv(vars, "MAX_LLM_ROUNDS", 6))
                .maxUniqueProducts(intEnv(vars, "MAX_UNIQUE_PRODUCTS", 100))
                .compactRecordsLimit(intEnv(vars, "COMPACT_RECORDS_LIMIT", 20))
                .maxDetailFetches(intEnv(vars, "MAX_DETAIL_FETCHES", 5))
                .maxRecommendations(intEnv(vars, "MAX_RECOMMENDATIONS", 3))
                .maxToolCallsPerRound(positiveIntEnv(
                        vars, "MAX_TOOL_CALLS_PER_ROUND", DEFAULT_MAX_TOOL_CALLS_PER_ROUND))
                .maxConcurrentToolExecutions(positiveIntEnv(
                        vars, "MAX_CONCURRENT_TOOL_EXECUTIONS", DEFAULT_MAX_CONCURRENT_TOOL_EXECUTIONS))
                .toolExecutionQueueCapacity(positiveIntEnv(
                        vars, "TOOL_EXECUTION_QUEUE_CAPACITY", DEFAULT_TOOL_EXECUTION_QUEUE_CAPACITY))
                .softDeadlineMs(longEnv(vars, "SEARCH_SOFT_DEADLINE_MS", 45_000))
                .hardDeadlineMs(longEnv(vars, "SEARCH_HARD_DEADLINE_MS", 90_000))
                .llmTimeoutMs(longEnv(vars, "LLM_TIMEOUT_MS", 60_000))
                .httpConnectTimeoutMs(intEnv(vars, "HTTP_CONNECT_TIMEOUT_MS", 10_000))
                .httpRequestTimeoutMs(intEnv(vars, "HTTP_REQUEST_TIMEOUT_MS", 20_000))
                .httpMaxRetries(intEnv(vars, "HTTP_MAX_RETRIES", 2))
                .paymentLogPath(value(vars, "PAYMENT_LOG_PATH", "payment-attempts.log"))
                .build();
    }

    public boolean mockMode() {
        return "mock".equals(checkoutMode);
    }

    public boolean manualMode() {
        return !mockMode();
    }

    public boolean llmConfigured() {
        return !llmBaseUrl.isBlank() && !llmApiKey.isBlank() && !llmModel.isBlank();
    }

    public String llmApiKeyEnvName() {
        return FREEMODEL_PROVIDER.equals(llmProvider) ? "FREEMODEL_API_KEY" : "LLM_API_KEY";
    }

    public String llmBaseUrlEnvName() {
        return FREEMODEL_PROVIDER.equals(llmProvider) ? "FREEMODEL_BASE_URL" : "LLM_BASE_URL";
    }

    public String llmModelEnvName() {
        return FREEMODEL_PROVIDER.equals(llmProvider) ? "FREEMODEL_MODEL" : "LLM_MODEL";
    }

    public List<String> missingLlmVariables() {
        List<String> missing = new ArrayList<>();
        if (llmBaseUrl.isBlank()) missing.add(llmBaseUrlEnvName());
        if (llmApiKey.isBlank()) missing.add(llmApiKeyEnvName());
        if (llmModel.isBlank()) missing.add(llmModelEnvName());
        return missing;
    }

    /**
     * Static validation only; no network calls are made during startup.
     */
    public List<String> llmValidationWarnings() {
        List<String> warnings = new ArrayList<>();
        if (FREEMODEL_PROVIDER.equals(llmProvider) && !llmApiKey.isBlank() && !llmApiKey.startsWith("fm_")) {
            warnings.add("FREEMODEL_API_KEY does not have the expected FreeModel 'fm_' prefix; connectivity is not verified at startup.");
        }
        if (llmApiKey.indexOf(' ') >= 0 || llmApiKey.indexOf('\t') >= 0 || llmApiKey.indexOf('\n') >= 0) {
            warnings.add(llmApiKeyEnvName() + " contains whitespace; check the value in .env.");
        }
        return warnings;
    }

    public boolean basalamTokenConfigured() {
        return !basalamToken.isBlank();
    }

    /**
     * Configuration warnings for Basalam credentials. Never includes credential values.
     */
    public List<String> basalamConfigWarnings() {
        List<String> warnings = new ArrayList<>();
        if (basalamLegacyTokenConfigured) {
            if (basalamCanonicalTokenConfigured) {
                warnings.add("Legacy BASALAM_TOKEN is set but ignored because BASALAM_ACCESS_TOKEN takes precedence; remove BASALAM_TOKEN.");
            } else {
                warnings.add("BASALAM_TOKEN is deprecated and currently used as a fallback; set BASALAM_ACCESS_TOKEN instead.");
            }
        }
        if (!basalamRefreshToken.isBlank()) {
            warnings.add("BASALAM_REFRESH_TOKEN is configured but unused; token refresh is not implemented because the API documentation does not define a refresh endpoint.");
        }
        return warnings;
    }

    public boolean realPaymentReady() {
        return enableRealPayment
                && maxPaymentAmountToman > 0
                && !payDriver.isBlank()
                && !paymentCallback.isBlank();
    }

    public List<String> missingRealPaymentSettings() {
        List<String> missing = new ArrayList<>();
        if (!enableRealPayment) missing.add("ENABLE_REAL_PAYMENT=true");
        if (maxPaymentAmountToman <= 0) missing.add("MAX_PAYMENT_AMOUNT");
        if (payDriver.isBlank()) missing.add("BASALAM_PAY_DRIVER");
        if (paymentCallback.isBlank()) missing.add("BASALAM_PAYMENT_CALLBACK");
        return missing;
    }

    @Override
    public String toString() {
        return "AppConfig{basalamBaseUrl='" + basalamBaseUrl + "', basalamToken=[REDACTED], " +
                "llmProvider='" + llmProvider + "', llmBaseUrl='" + llmBaseUrl + "', " +
                "llmApiKey=[REDACTED], llmModel='" + llmModel + "', " +
                "enableRealPayment=" + enableRealPayment + ", priceUnit=" + priceUnit +
                ", checkoutMode='" + checkoutMode + "', port=" + port + "}";
    }

    private static String normalizeProvider(String provider) {
        String p = provider == null ? "" : provider.trim().toLowerCase(Locale.ROOT);
        return p.isBlank() ? DEFAULT_LLM_PROVIDER : p;
    }

    private static String trimToEmpty(String value) {
        return value == null ? "" : value.trim();
    }

    private static String stripTrailingSlash(String value) {
        String v = value == null ? "" : value.trim();
        while (v.endsWith("/")) {
            v = v.substring(0, v.length() - 1);
        }
        return v;
    }

    private static String value(Map<String, String> env, String name, String fallback) {
        String v = env.get(name);
        return v == null ? fallback : v.trim();
    }

    private static String valueOrDefault(Map<String, String> env, String name, String fallback) {
        String v = env.get(name);
        if (v == null || v.isBlank()) return fallback;
        return v.trim();
    }

    private static boolean boolEnv(Map<String, String> env, String name, boolean fallback) {
        String v = env.get(name);
        if (v == null || v.isBlank()) return fallback;
        return v.trim().equalsIgnoreCase("true") || v.trim().equals("1");
    }

    private static PriceUnit effectivePriceUnit(String configured) {
        // Basalam product prices are raw Iranian rial integers. The legacy UNKNOWN default and
        // unrecognized values are upgraded to RIAL so the raw API number is displayed as-is
        // without any /10 conversion. An explicit legacy TOMAN setting remains supported for
        // configuration compatibility, but product-facing displays always state rial.
        PriceUnit parsed = PriceUnit.parse(configured);
        return parsed == PriceUnit.UNKNOWN ? PriceUnit.RIAL : parsed;
    }

    private static int intEnv(Map<String, String> env, String name, int fallback) {
        String v = env.get(name);
        if (v == null || v.isBlank()) return fallback;
        try {
            return Integer.parseInt(v.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static long longEnv(Map<String, String> env, String name, long fallback) {
        String v = env.get(name);
        if (v == null || v.isBlank()) return fallback;
        try {
            return Long.parseLong(v.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static int positiveIntEnv(Map<String, String> env, String name, int fallback) {
        String v = env.get(name);
        if (v == null || v.isBlank()) return fallback;
        try {
            return validatePositive(name, Integer.parseInt(v.trim()));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(name + " must be a positive integer");
        }
    }

    private static int validatePositive(String name, int value) {
        if (value < 1) {
            throw new IllegalArgumentException(name + " must be a positive integer");
        }
        return value;
    }

    public static final class Builder {
        private String basalamBaseUrl = "https://openapi.basalam.com";
        private String basalamToken = "";
        private String basalamRefreshToken = "";
        private boolean basalamCanonicalTokenConfigured;
        private boolean basalamLegacyTokenConfigured;
        private String llmProvider = DEFAULT_LLM_PROVIDER;
        private String llmBaseUrl = "";
        private String llmApiKey = "";
        private String llmModel = "";
        private boolean enableRealPayment = false;
        private long maxPaymentAmountToman = 0;
        private PriceUnit priceUnit = PriceUnit.RIAL;
        private String checkoutMode = "manual";
        private String payDriver = "";
        private String paymentCallback = "";
        private int port = 8080;
        private int maxLlmRounds = 6;
        private int maxUniqueProducts = 100;
        private int compactRecordsLimit = 20;
        private int maxDetailFetches = 5;
        private int maxRecommendations = 3;
        private int maxToolCallsPerRound = DEFAULT_MAX_TOOL_CALLS_PER_ROUND;
        private int maxConcurrentToolExecutions = DEFAULT_MAX_CONCURRENT_TOOL_EXECUTIONS;
        private int toolExecutionQueueCapacity = DEFAULT_TOOL_EXECUTION_QUEUE_CAPACITY;
        private long softDeadlineMs = 45_000;
        private long hardDeadlineMs = 90_000;
        private long llmTimeoutMs = 60_000;
        private int httpConnectTimeoutMs = 10_000;
        private int httpRequestTimeoutMs = 20_000;
        private int httpMaxRetries = 2;
        private String paymentLogPath = "payment-attempts.log";

        public Builder basalamBaseUrl(String v) { this.basalamBaseUrl = v; return this; }
        public Builder basalamToken(String v) { this.basalamToken = v; return this; }
        public Builder basalamRefreshToken(String v) { this.basalamRefreshToken = v; return this; }
        public Builder basalamCanonicalTokenConfigured(boolean v) { this.basalamCanonicalTokenConfigured = v; return this; }
        public Builder basalamLegacyTokenConfigured(boolean v) { this.basalamLegacyTokenConfigured = v; return this; }
        public Builder llmProvider(String v) { this.llmProvider = v; return this; }
        public Builder llmBaseUrl(String v) { this.llmBaseUrl = v; return this; }
        public Builder llmApiKey(String v) { this.llmApiKey = v; return this; }
        public Builder llmModel(String v) { this.llmModel = v; return this; }
        public Builder enableRealPayment(boolean v) { this.enableRealPayment = v; return this; }
        public Builder maxPaymentAmountToman(long v) { this.maxPaymentAmountToman = v; return this; }
        public Builder priceUnit(PriceUnit v) { this.priceUnit = v; return this; }
        public Builder checkoutMode(String v) { this.checkoutMode = v; return this; }
        public Builder payDriver(String v) { this.payDriver = v; return this; }
        public Builder paymentCallback(String v) { this.paymentCallback = v; return this; }
        public Builder port(int v) { this.port = v; return this; }
        public Builder maxLlmRounds(int v) { this.maxLlmRounds = v; return this; }
        public Builder maxUniqueProducts(int v) { this.maxUniqueProducts = v; return this; }
        public Builder compactRecordsLimit(int v) { this.compactRecordsLimit = v; return this; }
        public Builder maxDetailFetches(int v) { this.maxDetailFetches = v; return this; }
        public Builder maxRecommendations(int v) { this.maxRecommendations = v; return this; }
        public Builder maxToolCallsPerRound(int v) { this.maxToolCallsPerRound = v; return this; }
        public Builder maxConcurrentToolExecutions(int v) { this.maxConcurrentToolExecutions = v; return this; }
        public Builder toolExecutionQueueCapacity(int v) { this.toolExecutionQueueCapacity = v; return this; }
        public Builder softDeadlineMs(long v) { this.softDeadlineMs = v; return this; }
        public Builder hardDeadlineMs(long v) { this.hardDeadlineMs = v; return this; }
        public Builder llmTimeoutMs(long v) { this.llmTimeoutMs = v; return this; }
        public Builder httpConnectTimeoutMs(int v) { this.httpConnectTimeoutMs = v; return this; }
        public Builder httpRequestTimeoutMs(int v) { this.httpRequestTimeoutMs = v; return this; }
        public Builder httpMaxRetries(int v) { this.httpMaxRetries = v; return this; }
        public Builder paymentLogPath(String v) { this.paymentLogPath = v; return this; }

        public AppConfig build() {
            return new AppConfig(this);
        }
    }
}
