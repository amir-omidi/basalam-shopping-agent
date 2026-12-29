package com.basalam.llm;

public interface LlmClient {
    LlmResponse chat(LlmRequest request);

    /**
     * Deadline-aware chat call. {@code timeoutMs} is the remaining request budget in
     * milliseconds. Implementations must treat this as a hard upper bound for transport
     * waits (for example by clamping their HTTP request timeout), must not retry past it,
     * and must propagate interruption as an {@link LlmException} with code
     * {@code "interrupted"} (or preserve the interrupt status) when the caller cancels.
     * The method is intentionally required so no provider silently falls back to an
     * unbounded wait.
     */
    LlmResponse chat(LlmRequest request, long timeoutMs);
}
