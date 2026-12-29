package com.basalam.llm;

import com.basalam.config.AppConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Real network test. Skipped unless RUN_FREEMODEL_LIVE_TEST=true.
 * The API key is read from .env (FREEMODEL_API_KEY) or the environment; it is never printed.
 */
@EnabledIfEnvironmentVariable(named = "RUN_FREEMODEL_LIVE_TEST", matches = "true")
class FreeModelLiveConnectivityTest {
    @Test
    void realFreeModelConnectionAndToolCallingWork() {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        PrintStream out = new PrintStream(buffer, true, StandardCharsets.UTF_8);
        boolean ok = FreeModelConnectivityCheck.run(AppConfig.fromEnv(), out);
        assertTrue(ok, buffer.toString(StandardCharsets.UTF_8));
    }
}
