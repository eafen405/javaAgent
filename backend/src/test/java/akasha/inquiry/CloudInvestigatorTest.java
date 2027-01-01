package akasha.inquiry;

import akasha.SnapshotConfiguration;
import akasha.retrieval.EvidenceIndex.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.AssistantMessage.ToolCall;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class CloudInvestigatorTest {
    private final Reader reader = mock(Reader.class);
    private final ObjectMapper mapper = new ObjectMapper();
    private final ByteArrayOutputStream output = new ByteArrayOutputStream();
    private final Evidence evidence = new Evidence(reader, new Events(mapper, output));
    private final List<Prompt> prompts = new ArrayList<>();
    private static final String EMPTY = "{\"outcome\":\"insufficient\",\"paragraphs\":[]}";

    @Test
    void asksForOneMissingClueWithoutPublishingUnverifiedText() {
        var result = run(answer("""
                {"outcome":"clarify","cue":"place","paragraphs":[{"text":"invented","passageIds":[]}]}
                """));
        assertThat(result).containsOnlyOnce("event: delta").contains("这事发生在哪儿？", "clarify")
                .doesNotContain("invented", "cue");
        assertThat(prompts.getFirst().getInstructions().getFirst().getText()).contains("虚空终端", "说完就停");
    }

    @Test
    void emptyArchiveGetsOneShortAnswer() {
        assertThat(run(answer(EMPTY))).containsOnlyOnce("event: delta")
                .contains("档案里没查到这条。", "insufficient");
    }

    @Test
    void customSnapshotNeverUsesLighthouseClaimsEvenWithIdenticalIds() throws IOException {
        var agent = new DemoInvestigator(mapper, new SnapshotConfiguration("custom"));
        when(reader.search(anyString(), any())).thenReturn(List.of(passage("dock.1", "rumor")));
        evidence.publish(agent.investigate("守灯人昨晚真的提前熄灯了吗？", List.of(), evidence));
        assertThat(output.toString(UTF_8)).contains("server-dock.1", "insufficient", "线索在这几页。")
                .doesNotContain("船工", "值班簿");
    }

    @Test
    void onlyThreeToolsAndOnlyReadIdsAndServerOwnedCitations() {
        when(reader.search("dock", Mode.KEYWORD)).thenReturn(List.of(passage("a", "one")));
        when(reader.readContext("a")).thenReturn(List.of(passage("b", "one")));
        var result = run(tools(search(1), new ToolCall("b", "function", "readContext", "{\"passageId\":\"a\"}"),
                        new ToolCall("x", "function", "findRelated", "{\"passageId\":\"hidden\",\"sourceType\":\"BOOK\"}")),
                answer("""
                        {"outcome":"answered","paragraphs":[
                          {"text":"supported","passageIds":["a","b","a"]},
                          {"text":"invented","passageIds":["a","hidden"]},
                          {"text":"unsourced","passageIds":[]}]}
                        """));
        assertThat(result).contains("supported", "insufficient", "\"count\":0").containsOnlyOnce("server-a")
                .doesNotContain("server-b", "invented", "unsourced", "hidden", "KEYWORD");
        verify(reader, never()).findRelated(any(), any());
        assertThat(options(0).getToolCallbacks()).extracting(c -> c.getToolDefinition().name())
                .containsExactlyInAnyOrder("search", "readContext", "findRelated");
        assertThat(options(0).getInternalToolExecutionEnabled()).isFalse();
    }

    @Test
    void twoStagnantRoundsForceAnswerEvenWhenTranscriptionIdsChange() {
        when(reader.search(anyString(), any())).thenReturn(List.of(passage("1", "one")))
                .thenReturn(List.of(passage("2", "one"))).thenReturn(List.of(passage("3", "one")));
        run(tools(search(1)), tools(search(2)), tools(search(3)), answer(EMPTY));
        assertThat(options(3).getToolCallbacks()).isEmpty();
    }

    @Test
    void atMostEightCallsInOneBatchAndNoToolsEvenIfRequestedInFinalRound() {
        var many = IntStream.range(0, 10).mapToObj(this::search).toArray(ToolCall[]::new);
        var result = run(tools(many), tools(search(11)));
        verify(reader, times(8)).search("dock", Mode.KEYWORD);
        assertThat(options(1).getToolCallbacks()).isEmpty();
        assertThat(result).contains("event: delta", "insufficient").containsOnlyOnce("event: done");
    }

    @Test
    void fifthRoundIsOnlyForTheAnswerEvenWithNewOrigins() {
        var count = new AtomicInteger();
        when(reader.search(anyString(), any())).thenAnswer(i -> {
            String id = String.valueOf(count.incrementAndGet());
            return List.of(passage(id, id));
        });
        run(tools(search(1)), tools(search(2)), tools(search(3)), tools(search(4)), answer(EMPTY));
        assertThat(count.get()).isEqualTo(4);
        assertThat(options(4).getToolCallbacks()).isEmpty();
    }

    @Test
    void modelCannotSupplyCitationMetadataOrBypassTheLookup() {
        assertThatThrownBy(() -> run(answer("""
                {"outcome":"answered","paragraphs":[{"text":"guess","passageIds":["hidden"],"title":"fake"}]}
                """))).isInstanceOf(ApiErrors.ModelUnavailable.class);
        assertThat(output.toString(UTF_8)).doesNotContain("guess", "fake", "hidden", "event: done");
    }

    @Test
    void disconnectAfterFirstResponseStopsTheNextModelRequest() {
        var broken = new OutputStream() {
            int flushes;
            @Override public void write(int value) {}
            @Override public void flush() throws IOException {
                if (++flushes >= 2) throw new IOException();
            }
        };
        var agent = scripted(tools(search(1)), answer(EMPTY));
        var disconnected = new Evidence(reader, new Events(mapper, broken));
        assertThatThrownBy(() -> agent.investigate("test", List.of(), disconnected))
                .isInstanceOf(UncheckedIOException.class);
        assertThat(prompts).hasSize(1);
    }

    private CloudInvestigator scripted(ChatResponse... responses) {
        ChatModel model = prompt -> {
            prompts.add(prompt);
            return responses[prompts.size() - 1];
        };
        return new CloudInvestigator(model, mapper);
    }

    private String run(ChatResponse... responses) {
        evidence.publish(scripted(responses).investigate("test", List.of(), evidence));
        return output.toString(UTF_8);
    }

    private ToolCallingChatOptions options(int round) {
        return (ToolCallingChatOptions) prompts.get(round).getOptions();
    }

    private ToolCall search(int number) {
        return new ToolCall("call-" + number, "function", "search", "{\"query\":\"dock\",\"mode\":\"KEYWORD\"}");
    }

    private ChatResponse tools(ToolCall... calls) {
        var message = AssistantMessage.builder().content("").toolCalls(List.of(calls)).build();
        return new ChatResponse(List.of(new Generation(message)));
    }

    private ChatResponse answer(String json) {
        return new ChatResponse(List.of(new Generation(new AssistantMessage(json))));
    }

    private Passage passage(String id, String origin) {
        return new Passage(id, origin, SourceType.QUEST, "server-" + id, "location", null, "original", null);
    }
}
