package com.basalam.config;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * All configuration comes from environment variables. Secret values are never logged.
 */
public final class AppConfig {
    public final String basalamBaseUrl;
    public final String basalamToken;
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
    public final long softDeadlineMs;
    public final long hardDeadlineMs;
    public final long llmTimeoutMs;
    public final int httpConnectTimeoutMs;
    public final int httpRequestTimeoutMs;
    public final int httpMaxRetries;
    public final Path paymentLogPath;

    private AppConfig(Builder b) {
        this.basalamBaseUrl = stripTrailingSlash(b.basalamBaseUrl);
        this.basalamToken = b.basalamToken;
        this.llmBaseUrl = stripTrailingSlash(b.llmBaseUrl);
        this.llmApiKey = b.llmApiKey;
        this.llmModel = b.llmModel;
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
        this.softDeadlineMs = b.softDeadlineMs;
        this.hardDeadlineMs = b.hardDeadlineMs;
        this.llmTimeoutMs = b.llmTimeoutMs;
        this.httpConnectTimeoutMs = b.httpConnectTimeoutMs;
        this.httpRequestTimeoutMs = b.httpRequestTimeoutMs;
        this.httpMaxRetries = b.httpMaxRetries;
        this.paymentLogPath = Path.of(b.paymentLogPath);
    }

    public static AppConfig fromEnv() {
        return new Builder()
                .basalamBaseUrl(env("BASALAM_BASE_URL", "https://openapi.basalam.com"))
                .basalamToken(env("BASALAM_TOKEN", ""))
                .llmBaseUrl(env("LLM_BASE_URL", ""))
                .llmApiKey(env("LLM_API_KEY", ""))
                .llmModel(env("LLM_MODEL", ""))
                .enableRealPayment(boolEnv("ENABLE_REAL_PAYMENT", false))
                .maxPaymentAmountToman(longEnv("MAX_PAYMENT_AMOUNT", 0))
                .priceUnit(PriceUnit.parse(env("BASALAM_PRICE_UNIT", "UNKNOWN")))
                .checkoutMode(env("CHECKOUT_MODE", "manual").trim().toLowerCase())
                .payDriver(env("BASALAM_PAY_DRIVER", "").trim())
                .paymentCallback(env("BASALAM_PAYMENT_CALLBACK", "").trim())
                .port(intEnv("PORT", 8080))
                .maxLlmRounds(intEnv("MAX_LLM_ROUNDS", 6))
                .maxUniqueProducts(intEnv("MAX_UNIQUE_PRODUCTS", 100))
                .compactRecordsLimit(intEnv("COMPACT_RECORDS_LIMIT", 20))
                .maxDetailFetches(intEnv("MAX_DETAIL_FETCHES", 5))
                .maxRecommendations(intEnv("MAX_RECOMMENDATIONS", 3))
                .softDeadlineMs(longEnv("SEARCH_SOFT_DEADLINE_MS", 45_000))
                .hardDeadlineMs(longEnv("SEARCH_HARD_DEADLINE_MS", 90_000))
                .llmTimeoutMs(longEnv("LLM_TIMEOUT_MS", 60_000))
                .httpConnectTimeoutMs(intEnv("HTTP_CONNECT_TIMEOUT_MS", 10_000))
                .httpRequestTimeoutMs(intEnv("HTTP_REQUEST_TIMEOUT_MS", 20_000))
                .httpMaxRetries(intEnv("HTTP_MAX_RETRIES", 2))
                .paymentLogPath(env("PAYMENT_LOG_PATH", "payment-attempts.log"))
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

    public List<String> missingLlmVariables() {
        List<String> missing = new ArrayList<>();
        if (llmBaseUrl.isBlank()) missing.add("LLM_BASE_URL");
        if (llmApiKey.isBlank()) missing.add("LLM_API_KEY");
        if (llmModel.isBlank()) missing.add("LLM_MODEL");
        return missing;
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
                "llmBaseUrl='" + llmBaseUrl + "', llmApiKey=[REDACTED], llmModel='" + llmModel + "', " +
                "enableRealPayment=" + enableRealPayment + ", priceUnit=" + priceUnit +
                ", checkoutMode='" + checkoutMode + "', port=" + port + "}";
    }

    private static String stripTrailingSlash(String value) {
        String v = value == null ? "" : value.trim();
        while (v.endsWith("/")) {
            v = v.substring(0, v.length() - 1);
        }
        return v;
    }

    private static String env(String name, String fallback) {
        String v = System.getenv(name);
        return v == null ? fallback : v;
    }

    private static boolean boolEnv(String name, boolean fallback) {
        String v = System.getenv(name);
        if (v == null || v.isBlank()) return fallback;
        return v.trim().equalsIgnoreCase("true") || v.trim().equals("1");
    }

    private static int intEnv(String name, int fallback) {
        String v = System.getenv(name);
        if (v == null || v.isBlank()) return fallback;
        try {
            return Integer.parseInt(v.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static long longEnv(String name, long fallback) {
        String v = System.getenv(name);
        if (v == null || v.isBlank()) return fallback;
        try {
            return Long.parseLong(v.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    public static final class Builder {
        private String basalamBaseUrl = "https://openapi.basalam.com";
        private String basalamToken = "";
        private String llmBaseUrl = "";
        private String llmApiKey = "";
        private String llmModel = "";
        private boolean enableRealPayment = false;
        private long maxPaymentAmountToman = 0;
        private PriceUnit priceUnit = PriceUnit.UNKNOWN;
        private String checkoutMode = "manual";
        private String payDriver = "";
        private String paymentCallback = "";
        private int port = 8080;
        private int maxLlmRounds = 6;
        private int maxUniqueProducts = 100;
        private int compactRecordsLimit = 20;
        private int maxDetailFetches = 5;
        private int maxRecommendations = 3;
        private long softDeadlineMs = 45_000;
        private long hardDeadlineMs = 90_000;
        private long llmTimeoutMs = 60_000;
        private int httpConnectTimeoutMs = 10_000;
        private int httpRequestTimeoutMs = 20_000;
        private int httpMaxRetries = 2;
        private String paymentLogPath = "payment-attempts.log";

        public Builder basalamBaseUrl(String v) { this.basalamBaseUrl = v; return this; }
        public Builder basalamToken(String v) { this.basalamToken = v; return this; }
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
