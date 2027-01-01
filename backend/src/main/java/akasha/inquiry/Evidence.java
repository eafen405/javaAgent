package akasha.inquiry;

import akasha.inquiry.Investigator.Answer;
import akasha.inquiry.Investigator.Outcome;
import akasha.retrieval.EvidenceIndex.*;
import org.springframework.ai.tool.annotation.Tool;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Created once per request. Only these three methods are registered with Spring AI. */
final class Evidence {
    private record ToolEvent(String name, int count) {}
    private record Delta(String text, List<Passage> citations) {}
    private record Done(Outcome outcome) {}

    private final Reader reader;
    private final Events events;
    private final Map<String, Passage> read = new HashMap<>();

    Evidence(Reader reader, Events events) {
        this.reader = reader;
        this.events = events;
    }

    @Tool(description = "按原问中的短语、人物或事件检索，含本次授权的研究手记。优先选 KEYWORD。")
    public List<Passage> search(String query, Mode mode) {
        return record("search", query == null || query.isBlank() || mode == null
                ? List.of() : reader.search(query, mode));
    }

    @Tool(description = "回读已检出段落的同场景上下文，核实谁说了什么、是否亲历。")
    public List<Passage> readContext(String passageId) {
        return record("readContext", read.containsKey(passageId) ? reader.readContext(passageId) : List.of());
    }

    @Tool(description = "根据已检出段落查找指定类型的独立资料。用 BOOK 核对书面记录，用 NOTE 核对获准手记。")
    public List<Passage> findRelated(String passageId, SourceType sourceType) {
        return record("findRelated", read.containsKey(passageId) && sourceType != null
                ? reader.findRelated(passageId, sourceType) : List.of());
    }

    private List<Passage> record(String name, List<Passage> results) {
        results.forEach(passage -> read.putIfAbsent(passage.passageId(), passage));
        events.send("tool", new ToolEvent(name, results.size()));
        return results;
    }

    long origins() {
        return read.values().stream().map(Passage::originId).distinct().count();
    }

    void heartbeat() {
        events.heartbeat();
    }

    void publish(Answer answer) {
        if (answer == null || answer.outcome() == null || answer.paragraphs() == null) {
            throw new ApiErrors.ModelUnavailable();
        }
        if (answer.outcome() == Outcome.clarify) {
            // Select a question without publishing an unverified claim from the model.
            String question = switch (answer.cue()) {
                case "person" -> "你说的那个人，叫什么？";
                case "place" -> "这事发生在哪儿？";
                case "time" -> "你问的是哪个时期？";
                case "quote" -> "那句原话，还记得哪几个字？";
                case null, default -> "你指的是哪件事？";
            };
            events.send("delta", new Delta(question, List.of()));
            events.send("done", new Done(Outcome.clarify));
            return;
        }

        boolean published = false;
        boolean hasPublicSource = false;
        Outcome outcome = answer.outcome();
        for (var paragraph : answer.paragraphs()) {
            // A single unverified reference invalidates the whole assertion, not just the link.
            if (paragraph == null || paragraph.text() == null || paragraph.text().isBlank()
                    || paragraph.passageIds() == null || paragraph.passageIds().isEmpty()
                    || !read.keySet().containsAll(paragraph.passageIds())) {
                outcome = Outcome.insufficient;
                continue;
            }
            var citations = new LinkedHashMap<String, Passage>();
            for (String id : paragraph.passageIds()) {
                Passage passage = read.get(id);
                citations.putIfAbsent(passage.originId(), passage);
                hasPublicSource |= passage.sourceType() != SourceType.NOTE;
            }
            events.send("delta", new Delta(paragraph.text(), List.copyOf(citations.values())));
            published = true;
        }
        if (!published) {
            events.send("delta", new Delta(read.isEmpty() ? "档案里没查到这条。" : "线索到这儿就断了。", List.of()));
        }
        events.send("done", new Done(hasPublicSource ? outcome : Outcome.insufficient));
    }
}
