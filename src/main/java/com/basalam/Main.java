package com.basalam;

import com.basalam.agent.ShoppingAgent;
import com.basalam.basalam.BasalamApi;
import com.basalam.basalam.HttpBasalamApi;
import com.basalam.checkout.CheckoutGateway;
import com.basalam.checkout.ManualCheckoutGateway;
import com.basalam.checkout.MockCheckoutGateway;
import com.basalam.checkout.PaymentAttemptLog;
import com.basalam.checkout.PaymentService;
import com.basalam.config.AppConfig;
import com.basalam.llm.LlmClient;
import com.basalam.llm.OpenAiCompatibleLlmClient;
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
        if (args != null && args.length > 0 && ("--help".equals(args[0]) || "-h".equals(args[0]))) {
            printHelp();
            return;
        }

        AppConfig config = AppConfig.fromEnv();
        printStartupWarnings(config);

        BasalamApi api = new HttpBasalamApi(config);
        LlmClient llm = new OpenAiCompatibleLlmClient(config);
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
        if (!config.llmConfigured()) {
            System.out.println("WARNING: LLM is not fully configured. Missing env vars: "
                    + String.join(", ", config.missingLlmVariables()));
        }
        if (config.manualMode() && config.basalamToken.isBlank()) {
            System.out.println("WARNING: BASALAM_TOKEN is not set; user endpoints (wallet, invoices, orders) will fail.");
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
        System.out.println("  java -cp ... com.basalam.Main          Start the local web UI (127.0.0.1 only)");
        System.out.println("  java -cp ... com.basalam.Main probe    Run the Phase 0 read-only probe");
        System.out.println();
        System.out.println("Environment variables:");
        System.out.println("  BASALAM_TOKEN, LLM_BASE_URL, LLM_API_KEY, LLM_MODEL");
        System.out.println("  CHECKOUT_MODE=mock|manual (default manual)");
        System.out.println("  ENABLE_REAL_PAYMENT=true, MAX_PAYMENT_AMOUNT, BASALAM_PAY_DRIVER, BASALAM_PAYMENT_CALLBACK");
        System.out.println("  BASALAM_PRICE_UNIT=RIAL|TOMAN|UNKNOWN, PORT (default 8080)");
        System.out.println("  MAX_LLM_ROUNDS=6, MAX_UNIQUE_PRODUCTS=100, COMPACT_RECORDS_LIMIT=20, MAX_DETAIL_FETCHES=5");
    }
}
