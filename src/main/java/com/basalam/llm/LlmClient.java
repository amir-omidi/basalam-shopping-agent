package com.basalam.llm;

public interface LlmClient {
    LlmResponse chat(LlmRequest request);

    /**
     * Deadline-aware variant. Callers pass the remaining request budget; clients that
     * support transport timeouts should clamp them to this value. The default keeps
     * provider/fake compatibility.
     */
    default LlmResponse chat(LlmRequest request, long timeoutMs) {
        return chat(request);
    }
}
