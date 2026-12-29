package com.basalam.llm;

public interface LlmClient {
    LlmResponse chat(LlmRequest request);

    /**
     * Deadline-aware chat call. {@code timeoutMs} is the remaining request budget in
     * milliseconds. Implementations must treat this as a hard upper bound for transport
     * waits (for example by clamping their HTTP request timeout), must not retry past it,
     * and must propagate interruption as an {@link LlmException} with code
     * {@code "interrupted"} (or preserve the interrupt status) when the caller cancels.
     * The method is intentionally required (not a default) so no provider can silently
     * fall back to an unbounded wait. This is an intentional source-compatibility break:
     * every implementation must override it and either enforce the timeout or fail
     * explicitly; there is no timeout-ignoring compatibility adapter.
     */
    LlmResponse chat(LlmRequest request, long timeoutMs);
}
