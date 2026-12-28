package com.basalam.llm;

import java.util.Map;

public record LlmTool(String name, String description, Map<String, Object> parameters) {
}
