package com.basalam.llm;

public interface LlmClient {
    LlmResponse chat(LlmRequest request);
}
