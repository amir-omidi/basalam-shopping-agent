package com.basalam.llm;

import com.basalam.config.AppConfig;

/**
 * Chooses the concrete LlmClient implementation from configuration.
 * Unknown providers fail explicitly; there is no silent fallback to another provider or model.
 */
public final class LlmProviders {
    public static final String OPENAI_COMPATIBLE = "openai-compatible";

    private LlmProviders() {}

    public static boolean isSupported(String provider) {
        return FreeModelLlmClient.PROVIDER_ID.equals(provider) || OPENAI_COMPATIBLE.equals(provider);
    }

    public static LlmClient create(AppConfig config) {
        String provider = config.llmProvider;
        if (FreeModelLlmClient.PROVIDER_ID.equals(provider)) {
            return new FreeModelLlmClient(config);
        }
        if (OPENAI_COMPATIBLE.equals(provider)) {
            return new OpenAiCompatibleLlmClient(config);
        }
        throw new LlmException("Unsupported LLM provider: '" + provider
                + "'. Supported providers: freemodel, " + OPENAI_COMPATIBLE + ".");
    }
}
