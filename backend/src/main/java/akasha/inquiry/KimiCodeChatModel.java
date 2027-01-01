package akasha.inquiry;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Spring AI 1.1 drops provider-specific assistant fields when replaying tool calls. */
final class KimiCodeChatModel implements ChatModel {
    private static final Logger log = LoggerFactory.getLogger(KimiCodeChatModel.class);
    private static final String ORIGINAL = "kimi.assistant";
    private final RestClient client;
    private final ObjectMapper mapper;

    KimiCodeChatModel(String apiKey, RestClient.Builder http, ObjectMapper mapper) {
        this.mapper = mapper;
        this.client = http.baseUrl("https://api.kimi.com/coding/v1")
                .defaultHeaders(headers -> headers.setBearerAuth(apiKey))
                .defaultHeader("User-Agent", "Akasha/0.1 Spring-AI")
                .build();
    }

    @Override
    public ChatResponse call(Prompt prompt) {
        var body = mapper.createObjectNode().put("model", "k3.2-flash").put("reasoning_effort", "high")
                .put("max_completion_tokens", 8192).put("stream", false);
        var messages = body.putArray("messages");
        for (var message : prompt.getInstructions()) {
            switch (message) {
                case AssistantMessage assistant -> messages.add((JsonNode) assistant.getMetadata().get(ORIGINAL));
                case ToolResponseMessage tools -> tools.getResponses().forEach(result ->
                        messages.addObject().put("role", "tool").put("tool_call_id", result.id())
                                .put("content", result.responseData()));
                default -> messages.addObject().put("role", message.getMessageType().getValue())
                        .put("content", message.getText());
            }
        }
        addTools(body, (ToolCallingChatOptions) prompt.getOptions());
        try {
            var result = client.post().uri("/chat/completions").contentType(MediaType.APPLICATION_JSON)
                    .body(body).retrieve().body(JsonNode.class);
            if (result == null) throw new ApiErrors.ModelUnavailable();
            return response(result.required("choices").required(0));
        } catch (RestClientResponseException e) {
            log.warn("KIMI_HTTP_{}", e.getStatusCode().value());
            throw new ApiErrors.ModelUnavailable();
        }
    }

    private void addTools(ObjectNode body, ToolCallingChatOptions options) {
        if (options.getToolCallbacks().isEmpty()) return;
        var tools = body.putArray("tools");
        for (var callback : options.getToolCallbacks()) {
            var definition = callback.getToolDefinition();
            var function = tools.addObject().put("type", "function").putObject("function");
            function.put("name", definition.name()).put("description", definition.description());
            try {
                function.set("parameters", mapper.readTree(definition.inputSchema()));
            } catch (JsonProcessingException invalidSchema) {
                throw new IllegalStateException(invalidSchema);
            }
        }
    }

    private ChatResponse response(JsonNode choice) {
        var message = choice.required("message");
        var calls = new ArrayList<AssistantMessage.ToolCall>();
        for (var tool : message.path("tool_calls")) {
            var function = tool.required("function");
            calls.add(new AssistantMessage.ToolCall(tool.required("id").asText(), tool.required("type").asText(),
                    function.required("name").asText(), function.required("arguments").asText()));
        }
        if (!"assistant".equals(message.path("role").asText())
                || !(calls.isEmpty() ? "stop" : "tool_calls").equals(choice.path("finish_reason").asText())) {
            throw new ApiErrors.ModelUnavailable();
        }
        var reply = AssistantMessage.builder().content(message.path("content").asText("")).toolCalls(calls);
        // Only a tool turn needs replay. Its opaque fields stay in this inquiry's prompt history.
        if (!calls.isEmpty()) reply.properties(Map.of(ORIGINAL, message));
        return new ChatResponse(List.of(new Generation(reply.build())));
    }
}
