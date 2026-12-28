package com.basalam.support;

import com.basalam.llm.LlmClient;
import com.basalam.llm.LlmMessage;
import com.basalam.llm.LlmRequest;
import com.basalam.llm.LlmResponse;
import com.basalam.llm.LlmToolCall;
import com.basalam.llm.LlmUsage;
import com.basalam.util.Json;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Scriptable fake LLM for deterministic tests. Never calls a network or real provider.
 */
public class FakeLlmClient implements LlmClient {
    @FunctionalInterface
    public interface Handler {
        LlmResponse handle(LlmRequest request, int callIndex);
    }

    private final Handler handler;
    public final List<LlmRequest> requests = new ArrayList<>();
    private int calls;

    public FakeLlmClient(Handler handler) {
        this.handler = handler;
    }

    @Override
    public LlmResponse chat(LlmRequest request) {
        requests.add(request);
        return handler.handle(request, calls++);
    }

    public static LlmResponse toolCalls(int promptTokens, int completionTokens, LlmToolCall... calls) {
        return new LlmResponse(
                LlmMessage.assistantToolCalls(null, List.of(calls)),
                new LlmUsage(promptTokens, completionTokens, promptTokens + completionTokens));
    }

    public static LlmToolCall call(String id, String name, Object args) {
        String json = args instanceof String s ? s : Json.write(args);
        return new LlmToolCall(id, name, json);
    }

    public static LlmResponse text(String content) {
        return new LlmResponse(LlmMessage.assistant(content), new LlmUsage(10, 5, 15));
    }

    public static Map<String, Object> args(Object... keyValues) {
        Map<String, Object> m = new java.util.LinkedHashMap<>();
        for (int i = 0; i + 1 < keyValues.length; i += 2) {
            m.put(String.valueOf(keyValues[i]), keyValues[i + 1]);
        }
        return m;
    }

    public static List<LlmMessage> messagesOf(LlmRequest request) {
        return new ArrayList<>(request.messages());
    }

    public static String lastToolContent(LlmRequest request) {
        List<LlmMessage> msgs = request.messages();
        for (int i = msgs.size() - 1; i >= 0; i--) {
            if ("tool".equals(msgs.get(i).role())) {
                return msgs.get(i).content();
            }
        }
        return null;
    }
}
