package akasha.inquiry;

import akasha.SnapshotConfiguration;
import akasha.retrieval.EvidenceIndex.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Deterministic lighthouse narrative, with the same reader and citation checks as cloud inquiries. */
@Component
@Profile("demo & !cloud & !kimi")
class DemoInvestigator implements Investigator {
    private final String sample;

    DemoInvestigator(ObjectMapper mapper, SnapshotConfiguration snapshot) throws IOException {
        if (!snapshot.lighthouse()) {
            sample = null;
            return;
        }
        try (var input = new ClassPathResource("examples/question.json").getInputStream()) {
            sample = mapper.readTree(input).required("question").asText();
        }
    }

    @Override
    public String mode() {
        return "demo";
    }

    @Override
    public Answer investigate(String question, List<Note> selected, Evidence evidence) {
        var paragraphs = new ArrayList<Paragraph>();
        Outcome outcome = Outcome.insufficient;
        if (sample == null) {
            var hits = evidence.search(question, Mode.KEYWORD).stream().map(Passage::passageId).toList();
            if (!hits.isEmpty()) {
                paragraphs.add(new Paragraph("找到这些相关原文。仅凭关键词命中还不能确认结论。", hits));
            }
            return new Answer(Outcome.insufficient, paragraphs);
        }
        if (sample.equals(question.strip())) {
            evidence.search("提前熄了灯", Mode.KEYWORD);
            evidence.readContext("dock.1");
            var records = evidence.findRelated("dock.1", SourceType.BOOK);
            var dock = List.of("dock.1", "dock.2");
            if (records.stream().anyMatch(p -> "log.1".equals(p.passageId()))) {
                paragraphs.add(new Paragraph("船工说提前熄了灯，但他自己也承认这只是转述。", dock));
                paragraphs.add(new Paragraph("值班簿记载灯芯一直燃到天亮，遮板故障更能解释码头上看不见灯光的原因。",
                        List.of("log.1")));
                outcome = Outcome.answered;
            } else {
                paragraphs.add(new Paragraph("船工说守灯人提前熄了灯，但他没有亲眼见到。目前只有转述，还不能确认灯是否真的熄灭。", dock));
            }
        } else if (selected.isEmpty()) {
            return new Answer(Outcome.clarify, List.of());
        }
        if (!selected.isEmpty()) {
            var ids = evidence.search(selected.getFirst().title(), Mode.KEYWORD).stream()
                    .filter(p -> p.sourceType() == SourceType.NOTE).map(Passage::passageId).toList();
            if (!ids.isEmpty()) {
                paragraphs.add(new Paragraph("本次授权的手记可供对照，不能单独证明剧情事实。", ids));
            }
        }
        return new Answer(outcome, paragraphs);
    }
}
