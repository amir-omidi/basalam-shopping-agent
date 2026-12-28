package com.basalam.llm;

import java.util.List;

public record LlmRequest(List<LlmMessage> messages, List<LlmTool> tools) {
    public LlmRequest {
        messages = List.copyOf(messages);
        tools = List.copyOf(tools);
    }
}
