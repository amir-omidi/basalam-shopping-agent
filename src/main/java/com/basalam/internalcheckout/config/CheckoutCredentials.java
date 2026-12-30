package com.basalam.internalcheckout.config;

import com.basalam.config.DotEnv;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Environment-only credentials for the optional live read-only internal gateway.
 * Values are never included in previews, results, logs, or exception messages.
 */
public record CheckoutCredentials(String internalBearerToken, String internalCookie) {
    public static final String ENV_BEARER = "CHECKOUT_INTERNAL_BEARER_TOKEN";
    public static final String ENV_COOKIE = "CHECKOUT_INTERNAL_COOKIE";

    public CheckoutCredentials {
        internalBearerToken = internalBearerToken == null ? "" : internalBearerToken.trim();
        internalCookie = internalCookie == null ? "" : internalCookie.trim();
    }

    public static CheckoutCredentials fromEnvironment() {
        Map<String, String> values = new LinkedHashMap<>(DotEnv.load(Path.of(".env")));
        values.putAll(System.getenv());
        return new CheckoutCredentials(
                values.getOrDefault(ENV_BEARER, ""),
                values.getOrDefault(ENV_COOKIE, ""));
    }

    public boolean internalConfigured() {
        return !internalBearerToken.isBlank() || !internalCookie.isBlank();
    }
}
