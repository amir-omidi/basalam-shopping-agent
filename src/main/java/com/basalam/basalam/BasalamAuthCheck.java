package com.basalam.basalam;

import com.basalam.config.AppConfig;
import com.basalam.model.UserProfile;

import java.io.PrintStream;

/**
 * Explicit, read-only Basalam authentication check.
 *
 * <p>Calls only the documented {@code GET /v1/users/me} endpoint through the existing
 * {@link HttpBasalamApi}. It never prints credentials, request headers, or the raw
 * profile response. Not called during normal startup.</p>
 */
public final class BasalamAuthCheck {
    private BasalamAuthCheck() {}

    public static void main(String[] args) {
        boolean ok = run(AppConfig.fromEnv(), System.out);
        if (!ok) {
            System.exit(1);
        }
    }

    public static boolean run(AppConfig config, PrintStream out) {
        out.println("Basalam authentication check");
        out.println("Base URL: " + config.basalamBaseUrl);
        out.println("BASALAM_ACCESS_TOKEN: "
                + (config.basalamTokenConfigured() ? "configured (hidden)" : "NOT CONFIGURED"));
        for (String warning : config.basalamConfigWarnings()) {
            out.println("WARNING: " + warning);
        }

        if (!config.basalamTokenConfigured()) {
            out.println("FAIL: BASALAM_ACCESS_TOKEN is missing (legacy BASALAM_TOKEN fallback is also empty).");
            out.println("RESULT: Basalam authentication FAILED.");
            return false;
        }

        try {
            BasalamApi api = new HttpBasalamApi(config);
            UserProfile me = api.getMe();
            out.println("GET /v1/users/me: OK (user id " + me.id() + ")");
            out.println("RESULT: Basalam authentication VERIFIED.");
            return true;
        } catch (BasalamException e) {
            String status = e.statusCode() > 0 ? " (HTTP " + e.statusCode() + ")" : "";
            String message = safeMessage(e, config);
            out.println("GET /v1/users/me: FAIL " + e.kind() + status + message);
            out.println("RESULT: Basalam authentication FAILED.");
            return false;
        } catch (RuntimeException e) {
            // Do not print arbitrary exception messages: they might contain sensitive data.
            out.println("GET /v1/users/me: FAIL " + e.getClass().getSimpleName());
            out.println("RESULT: Basalam authentication FAILED.");
            return false;
        }
    }

    private static String safeMessage(BasalamException e, AppConfig config) {
        String message = e.getMessage();
        if (message == null || message.isBlank()) {
            return "";
        }
        if (config.basalamTokenConfigured()) {
            message = message.replace(config.basalamToken, "[REDACTED]");
        }
        if (config.basalamRefreshToken != null && !config.basalamRefreshToken.isBlank()) {
            message = message.replace(config.basalamRefreshToken, "[REDACTED]");
        }
        return " - " + message;
    }
}
