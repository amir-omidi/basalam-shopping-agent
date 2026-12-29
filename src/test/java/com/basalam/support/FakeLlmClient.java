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
    public final List<Long> timeoutMs = new ArrayList<>();
    private int calls;

    public FakeLlmClient(Handler handler) {
        this.handler = handler;
    }

    @Override
    public LlmResponse chat(LlmRequest request) {
        return handleRequest(request, null);
    }

    @Override
    public LlmResponse chat(LlmRequest request, long timeout) {
        return handleRequest(request, timeout);
    }

    private LlmResponse handleRequest(LlmRequest request, Long timeout) {
        requests.add(request);
        if (timeout != null) {
            timeoutMs.add(timeout);
        }
        return handler.handle(request, calls++);
    }

    public static LlmResponse withFinish(LlmResponse response, String finishReason) {
        return new LlmResponse(response.message(), response.usage(), finishReason);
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
