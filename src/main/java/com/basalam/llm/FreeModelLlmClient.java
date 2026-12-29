package com.basalam.llm;

import com.basalam.config.AppConfig;

/**
 * FreeModel provider implementation (OpenAI-compatible Chat Completions API).
 * Default endpoint: https://freemodel.in/v1/chat/completions
 * Default model: glm-5.3-flash (free plan)
 * Auth: Authorization: Bearer <FREEMODEL_API_KEY>
 */
public class FreeModelLlmClient extends OpenAiCompatibleLlmClient {
    public static final String PROVIDER_ID = AppConfig.FREEMODEL_PROVIDER;
    public static final String DEFAULT_BASE_URL = AppConfig.FREEMODEL_DEFAULT_BASE_URL;
    public static final String DEFAULT_MODEL = AppConfig.FREEMODEL_DEFAULT_MODEL;
    public static final String CHAT_COMPLETIONS_PATH = "/chat/completions";
    public static final String MODELS_PATH = "/models";
    public static final String DEFAULT_CHAT_COMPLETIONS_URL = DEFAULT_BASE_URL + CHAT_COMPLETIONS_PATH;
    public static final String DEFAULT_MODELS_URL = DEFAULT_BASE_URL + MODELS_PATH;

    public FreeModelLlmClient(AppConfig config) {
        super(config, "FreeModel");
    }

    public static String chatCompletionsUrl(String baseUrl) {
        return resolveEndpoint(baseUrl);
    }

    public static String modelsUrl(String baseUrl) {
        String base = baseUrl == null ? "" : baseUrl.trim();
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        if (base.endsWith(CHAT_COMPLETIONS_PATH)) {
            base = base.substring(0, base.length() - CHAT_COMPLETIONS_PATH.length());
        }
        if (base.endsWith(MODELS_PATH)) return base;
        if (base.endsWith("/v1")) return base + MODELS_PATH;
        return base + "/v1" + MODELS_PATH;
    }
}
