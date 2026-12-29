package com.basalam.basalam;

import com.basalam.config.AppConfig;
import com.basalam.model.UserProfile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Real read-only Basalam authentication test. Skipped unless RUN_BASALAM_LIVE_TEST=true.
 * The token is read from .env (BASALAM_ACCESS_TOKEN or legacy BASALAM_TOKEN) or the
 * environment and is never printed. This test only calls GET /v1/users/me.
 */
@EnabledIfEnvironmentVariable(named = "RUN_BASALAM_LIVE_TEST", matches = "true")
class BasalamLiveAuthTest {
    @Test
    void realGetMeValidatesConfiguredAccessToken() {
        AppConfig config = AppConfig.fromEnv();
        assertTrue(config.basalamTokenConfigured(),
                "BASALAM_ACCESS_TOKEN (or legacy BASALAM_TOKEN) must be configured for the live test");

        UserProfile me = new HttpBasalamApi(config).getMe();
        assertTrue(me.id() > 0, "GET /v1/users/me returned no positive user id");
    }
}
