package com.basalam.llm;

import java.util.List;
import java.util.Map;

/**
 * Provider-independent chat request. responseFormat and toolChoice are optional extensions
 * understood by OpenAI-compatible providers.
 */
public record LlmRequest(List<LlmMessage> messages, List<LlmTool> tools,
                         Map<String, Object> responseFormat, Object toolChoice) {
    public LlmRequest {
        messages = messages == null ? List.of() : List.copyOf(messages);
        tools = tools == null ? List.of() : List.copyOf(tools);
    }

    public LlmRequest(List<LlmMessage> messages, List<LlmTool> tools) {
        this(messages, tools, null, null);
    }

    public LlmRequest(List<LlmMessage> messages, List<LlmTool> tools, Map<String, Object> responseFormat) {
        this(messages, tools, responseFormat, null);
    }
}
