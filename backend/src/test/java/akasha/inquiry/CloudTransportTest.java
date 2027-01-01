package akasha.inquiry;

import akasha.SnapshotConfiguration;
import akasha.notes.NoteService;
import akasha.retrieval.InMemoryEvidenceIndex;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Map;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class CloudTransportTest {
    private static final String QUESTION = """
            {"question":"守灯人昨晚真的提前熄灯了吗？","progressId":"start","noteIds":[]}
            """;
    private static final String ENDPOINT = "https://api.deepseek.com/chat/completions";
    private static final String KIMI = "https://api.kimi.com/coding/v1/chat/completions";
    private final ObjectMapper mapper = new ObjectMapper();
    private final RestClient.Builder http = RestClient.builder();
    private final MockRestServiceServer provider = MockRestServiceServer.bindTo(http).build();
    private InMemoryEvidenceIndex index;

    @BeforeEach
    void load() throws Exception {
        try (var table = new ClassPathResource("examples/progress.json").getInputStream();
             var passages = new ClassPathResource("examples/passages.jsonl").getInputStream()) {
            index = new InMemoryEvidenceIndex(table, passages);
        }
    }

    @Test
    void sendsToolsAndOnlyVisibleResultsThroughTheSpringAiAdapter() throws Exception {
        var function = Map.of("name", "search", "arguments", "{\"query\":\"熄灯\",\"mode\":\"KEYWORD\"}");
        var toolCall = Map.of("id", "s1", "type", "function", "function", function);
        var first = completion("tool_calls", Map.of("role", "assistant", "tool_calls", List.of(toolCall)));
        var second = completion("stop", Map.of("role", "assistant", "content", """
                {"outcome":"insufficient","paragraphs":[{"text":"仅有船工说法。","passageIds":["dock.1"]}]}
                """));
        provider.expect(requestTo(ENDPOINT)).andExpect(jsonPath("$.model").value("test-model"))
                .andExpect(jsonPath("$.tools.length()").value(3))
                .andExpect(jsonPath("$.messages.length()").value(2))
                .andRespond(withSuccess(first, APPLICATION_JSON));
        provider.expect(requestTo(ENDPOINT)).andExpect(jsonPath("$.messages[3].role").value("tool"))
                .andExpect(jsonPath("$.messages[3].tool_call_id").value("s1"))
                .andExpect(jsonPath("$.messages[3].content").value(org.hamcrest.Matchers.containsString("dock.1")))
                .andRespond(withSuccess(second, APPLICATION_JSON));
        assertThat(inquire()).contains("event: tool", "dock.1", "仅有船工说法。", "insufficient")
                .doesNotContain("值班簿", "log.1", "event: error", "test-model");
        provider.verify();
    }

    @Test
    void kimiUsesSubscriptionFlashHighAndReplaysTheOriginalToolTurnPrivately() throws Exception {
        var function = Map.of("name", "search", "arguments", "{\"query\":\"熄灯\",\"mode\":\"KEYWORD\"}");
        var tool = Map.of("id", "k1", "type", "function", "function", function);
        var first = completion("tool_calls", Map.of("role", "assistant", "content", "",
                "reasoning_content", "opaque-test-marker", "tool_calls", List.of(tool)));
        var last = completion("stop", Map.of("role", "assistant", "reasoning_content", "private-marker", "content", """
                {"outcome":"insufficient","paragraphs":[{"text":"仅有转述。","passageIds":["dock.1"]}]}
                """));
        provider.expect(requestTo(KIMI)).andExpect(jsonPath("$.model").value("k3.2-flash"))
                .andExpect(jsonPath("$.reasoning_effort").value("high"))
                .andExpect(jsonPath("$.messages[0].role").value("system"))
                .andExpect(jsonPath("$.messages[1].role").value("user"))
                .andExpect(jsonPath("$.tools.length()").value(3))
                .andExpect(jsonPath("$.tools[0].function.parameters.type").value("object"))
                .andExpect(jsonPath("$.temperature").doesNotExist())
                .andRespond(withSuccess(first, APPLICATION_JSON));
        provider.expect(requestTo(KIMI)).andExpect(jsonPath("$.reasoning_effort").value("high"))
                .andExpect(jsonPath("$.messages[2].reasoning_content").value("opaque-test-marker"))
                .andExpect(jsonPath("$.messages[2].tool_calls[0].id").value("k1"))
                .andExpect(jsonPath("$.messages[3].tool_call_id").value("k1"))
                .andExpect(jsonPath("$.messages[3].content").value(org.hamcrest.Matchers.containsString("dock.1")))
                .andRespond(withSuccess(last, APPLICATION_JSON));
        assertThat(inquire(new KimiCodeChatModel("test-only", http, mapper)))
                .contains("event: tool", "dock.1", "仅有转述。", "insufficient")
                .doesNotContain("marker", "reasoning_content", "log.1", "event: error", "test-only");
        provider.verify();
    }

    @Test
    void kimiRejectsMissingKeyAndDoesNotFallBackOnForbidden() throws Exception {
        var web = controller(new CloudConfiguration().kimiInvestigator("", mapper));
        web.perform(post("/api/v1/inquiries").contentType(APPLICATION_JSON).content(QUESTION))
                .andExpect(request().asyncNotStarted()).andExpect(status().isServiceUnavailable());
        provider.expect(requestTo(KIMI)).andRespond(withForbiddenRequest().body("provider detail"));
        assertThat(inquire(new KimiCodeChatModel("test-only", http, mapper)))
                .containsOnlyOnce("event: error").contains("MODEL_UNAVAILABLE")
                .doesNotContain("provider detail", "event: done", "test-only");
        provider.verify();
    }

    @Test
    void providerFailureDoesNotRetryOrPublishPrivateErrorDetails() throws Exception {
        provider.expect(requestTo(ENDPOINT)).andRespond(withServerError().body("private failure"));
        assertThat(inquire()).containsOnlyOnce("event: error").contains("MODEL_UNAVAILABLE")
                .doesNotContain("private failure", "event: done");
        provider.verify();
    }

    @Test
    void missingKeyNeverSilentlyUsesDemo() throws Exception {
        var web = controller(new CloudConfiguration().cloudInvestigator("", "test-model", mapper));
        web.perform(get("/api/v1/progress")).andExpect(header().string("X-Akasha-Mode", "cloud"));
        web.perform(post("/api/v1/inquiries").contentType(APPLICATION_JSON).content(QUESTION))
                .andExpect(request().asyncNotStarted()).andExpect(status().isServiceUnavailable())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.code")
                        .value("MODEL_UNAVAILABLE"));
    }

    private String completion(String reason, Map<String, ?> message) throws Exception {
        var choice = Map.of("index", 0, "finish_reason", reason, "message", message);
        return mapper.writeValueAsString(Map.of("id", "local", "model", "test-model", "created", 1,
                "object", "chat.completion", "choices", List.of(choice)));
    }

    private MockMvc controller(Investigator investigator) {
        var controller = new InquiryController(index, new NoteService(index), investigator, mapper,
                new SnapshotConfiguration(""));
        return MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new ApiErrors()).build();
    }

    private String inquire() throws Exception {
        return inquire(CloudConfiguration.model("test-only", "test-model", http));
    }

    private String inquire(ChatModel model) throws Exception {
        var web = controller(new CloudInvestigator(model, mapper));
        var pending = web.perform(post("/api/v1/inquiries").contentType(APPLICATION_JSON).content(QUESTION))
                .andExpect(request().asyncStarted()).andReturn();
        return web.perform(asyncDispatch(pending)).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString(UTF_8);
    }
}
