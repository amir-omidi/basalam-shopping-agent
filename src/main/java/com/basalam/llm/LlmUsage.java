package com.basalam.llm;

public record LlmUsage(Integer promptTokens, Integer completionTokens, Integer totalTokens) {
    public LlmUsage {
        promptTokens = promptTokens == null ? 0 : promptTokens;
        completionTokens = completionTokens == null ? 0 : completionTokens;
        totalTokens = totalTokens == null ? 0 : totalTokens;
    }

    public static LlmUsage zero() {
        return new LlmUsage(0, 0, 0);
    }

    public LlmUsage plus(LlmUsage other) {
        if (other == null) return this;
        return new LlmUsage(
                safe(promptTokens) + safe(other.promptTokens),
                safe(completionTokens) + safe(other.completionTokens),
                safe(totalTokens) + safe(other.totalTokens)
        );
    }

    private static int safe(Integer v) {
        return v == null ? 0 : v;
    }
}
