package com.basalam.llm;

public record LlmResponse(LlmMessage message, LlmUsage usage) {
    public LlmResponse {
        usage = usage == null ? LlmUsage.zero() : usage;
    }
}
