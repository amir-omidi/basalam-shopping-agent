package com.basalam;

import com.basalam.agent.ShoppingAgent;
import com.basalam.basalam.BasalamApi;
import com.basalam.basalam.BasalamAuthCheck;
import com.basalam.basalam.HttpBasalamApi;
import com.basalam.checkout.CheckoutGateway;
import com.basalam.checkout.ManualCheckoutGateway;
import com.basalam.checkout.MockCheckoutGateway;
import com.basalam.checkout.PaymentAttemptLog;
import com.basalam.checkout.PaymentService;
import com.basalam.config.AppConfig;
import com.basalam.llm.FreeModelConnectivityCheck;
import com.basalam.llm.LlmClient;
import com.basalam.llm.LlmProviders;
import com.basalam.probe.Phase0Probe;
import com.basalam.web.WebServer;

import java.nio.file.Path;
import java.util.List;

public final class Main {
    private Main() {}

    public static void main(String[] args) {
        if (args != null && args.length > 0 && "probe".equalsIgnoreCase(args[0])) {
            Phase0Probe.main(new String[0]);
            return;
        }
        if (args != null && args.length > 0 && "connectivity".equalsIgnoreCase(args[0])) {
            boolean ok = FreeModelConnectivityCheck.run(AppConfig.fromEnv(), System.out);
            if (!ok) {
                System.exit(1);
            }
            return;
        }
        if (args != null && args.length > 0 && "auth-check".equalsIgnoreCase(args[0])) {
            boolean ok = BasalamAuthCheck.run(AppConfig.fromEnv(), System.out);
            if (!ok) {
                System.exit(1);
            }
            return;
        }
        if (args != null && args.length > 0 && ("--help".equals(args[0]) || "-h".equals(args[0]))) {
            printHelp();
            return;
        }

        AppConfig config = AppConfig.fromEnv();
        printStartupWarnings(config);

        BasalamApi api = new HttpBasalamApi(config);
        LlmClient llm = LlmProviders.create(config);
        CheckoutGateway gateway = config.mockMode()
                ? new MockCheckoutGateway()
                : new ManualCheckoutGateway(api, config);
        Path logPath = config.mockMode()
                ? config.paymentLogPath.resolveSibling("mock-" + config.paymentLogPath.getFileName())
                : config.paymentLogPath;

        PaymentAttemptLog attemptLog = new PaymentAttemptLog(logPath);
        PaymentService paymentService = new PaymentService(config, gateway, attemptLog);
        ShoppingAgent agent = new ShoppingAgent(config, llm, api, gateway, paymentService);

        WebServer server = new WebServer(agent, config);
        server.start();
        Runtime.getRuntime().addShutdownHook(new Thread(server::stop));
        System.out.println("Basalam shopping agent is running at http://127.0.0.1:" + server.port());
        System.out.println("Checkout mode: " + (gateway.isMock() ? "mock (demo, no write calls)" : "manual (real API)"));
        System.out.println("Real payment enabled: " + (config.realPaymentReady() ? "yes" : "no (fail-closed)"));
        System.out.println("Payment attempt log: " + logPath.toAbsolutePath());
    }

    private static void printStartupWarnings(AppConfig config) {
        System.out.println("LLM provider: " + config.llmProvider);
        System.out.println("LLM model: " + config.llmModel);
        System.out.println("LLM base URL: " + config.llmBaseUrl);
        System.out.println("LLM API key (" + config.llmApiKeyEnvName() + "): "
                + (config.llmApiKey.isBlank() ? "NOT CONFIGURED (paste key into .env)" : "configured (hidden)"));
        if (!LlmProviders.isSupported(config.llmProvider)) {
            System.out.println("WARNING: Unsupported LLM_PROVIDER '" + config.llmProvider
                    + "'. Supported: freemodel, " + LlmProviders.OPENAI_COMPATIBLE);
        }
        if (!config.llmConfigured()) {
            System.out.println("WARNING: LLM is not fully configured. Missing env vars: "
                    + String.join(", ", config.missingLlmVariables()));
        }
        for (String warning : config.llmValidationWarnings()) {
            System.out.println("WARNING: " + warning);
        }
        if (config.manualMode() && !config.basalamTokenConfigured()) {
            System.out.println("WARNING: BASALAM_ACCESS_TOKEN is not set (legacy BASALAM_TOKEN fallback is also empty); "
                    + "authenticated user endpoints (e.g. /v1/users/me, wallet, invoices, orders) will fail.");
        }
        for (String warning : config.basalamConfigWarnings()) {
            System.out.println("WARNING: " + warning);
        }
        if (config.manualMode() && !config.realPaymentReady()) {
            List<String> missing = config.missingRealPaymentSettings();
            System.out.println("Real payment is disabled/fail-closed. Missing settings: " + String.join(", ", missing));
        }
        if (config.priceUnit == com.basalam.config.PriceUnit.UNKNOWN) {
            System.out.println("NOTE: BASALAM_PRICE_UNIT is not confirmed; amounts are shown without a Toman/Rial conversion.");
        }
    }

    private static void printHelp() {
        System.out.println("Usage:");
        System.out.println("  java -cp ... com.basalam.Main                 Start the local web UI (127.0.0.1 only)");
        System.out.println("  java -cp ... com.basalam.Main connectivity    Run the real FreeModel connectivity and tool-calling check");
        System.out.println("  java -cp ... com.basalam.Main auth-check     Verify BASALAM_ACCESS_TOKEN via GET /v1/users/me (read-only)");
        System.out.println("  java -cp ... com.basalam.Main probe           Run the Phase 0 read-only probe");
        System.out.println();
        System.out.println("Environment variables (also loaded from .env, real env wins):");
        System.out.println("  LLM_PROVIDER=freemodel");
        System.out.println("  FREEMODEL_BASE_URL=https://freemodel.in/v1, FREEMODEL_API_KEY, FREEMODEL_MODEL=glm-5.3-flash");
        System.out.println("  BASALAM_ACCESS_TOKEN (canonical; legacy BASALAM_TOKEN fallback), BASALAM_BASE_URL");
        System.out.println("  BASALAM_REFRESH_TOKEN (loaded but unused; token refresh is not documented/implemented)");
        System.out.println("  CHECKOUT_MODE=mock|manual (default manual)");
        System.out.println("  ENABLE_REAL_PAYMENT=true, MAX_PAYMENT_AMOUNT, BASALAM_PAY_DRIVER, BASALAM_PAYMENT_CALLBACK");
        System.out.println("  BASALAM_PRICE_UNIT=RIAL|TOMAN|UNKNOWN, PORT (default 8080)");
        System.out.println("  MAX_LLM_ROUNDS=6, MAX_UNIQUE_PRODUCTS=100, COMPACT_RECORDS_LIMIT=20, MAX_DETAIL_FETCHES=5");
        System.out.println("  MAX_RECOMMENDATIONS=3, MAX_TOOL_CALLS_PER_ROUND=8, MAX_CONCURRENT_TOOL_EXECUTIONS=5, TOOL_EXECUTION_QUEUE_CAPACITY=8");
    }
}
