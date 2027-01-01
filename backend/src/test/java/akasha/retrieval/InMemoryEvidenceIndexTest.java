package akasha.retrieval;

import akasha.retrieval.EvidenceIndex.Mode;
import akasha.retrieval.EvidenceIndex.Note;
import akasha.retrieval.EvidenceIndex.Passage;
import akasha.retrieval.EvidenceIndex.Progress;
import akasha.retrieval.EvidenceIndex.Reader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static akasha.retrieval.EvidenceIndex.Mode.KEYWORD;
import static akasha.retrieval.EvidenceIndex.SourceType.*;
import static org.assertj.core.api.Assertions.*;

class InMemoryEvidenceIndexTest {
    private EvidenceIndex example() throws IOException {
        try (var progress = new ClassPathResource("examples/progress.json").getInputStream();
             var passages = new ClassPathResource("examples/passages.jsonl").getInputStream()) {
            return new InMemoryEvidenceIndex(progress, passages);
        }
    }

    @Test
    void opensTheExampleAtEachProgressAndKeepsTranscriptionsAddressable() throws IOException {
        EvidenceIndex index = example();
        assertThat(index.progress()).containsExactly(new Progress("start", "序章"), new Progress("morning", "第一章"));
        assertThatThrownBy(() -> index.progress().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatIllegalArgumentException().isThrownBy(() -> index.open("missing", List.of()));
        assertThatIllegalArgumentException().isThrownBy(() -> index.open(null, List.of()));

        Reader start = index.open("start", List.of());
        assertThat(start.readContext("dock.1")).extracting(Passage::passageId).containsExactly("dock.1", "dock.2");
        assertThat(start.readContext("dock.3")).extracting(Passage::passageId).containsExactly("dock.3");
        assertThat(start.readContext("copy.1")).extracting(Passage::passageId).containsExactly("copy.1");
        assertThat(start.findRelated("dock.1", QUEST)).isEmpty();
        assertThat(start.findRelated("dock.1", BOOK)).isEmpty();
        assertThat(start.findRelated("log.1", QUEST)).isEmpty();
        assertThat(start.readContext("log.1")).isEmpty();
        assertThat(start.search("灯塔值班簿", KEYWORD)).isEmpty();

        Reader morning = index.open("morning", List.of());
        assertThat(morning.findRelated("dock.1", BOOK)).containsExactly(new Passage("log.1", "log-entry", BOOK,
                "灯塔值班簿", "清晨记录", null, "灯芯一直燃到天亮。朝码头一侧的遮板卡住了。", null));
        assertThat(morning.findRelated("log.1", QUEST)).extracting(Passage::passageId)
                .containsExactly("dock.1", "dock.2");
    }

    @Test
    void reloadingTheExamplePreservesFivePassagesAndFourOrigins() throws IOException {
        for (EvidenceIndex index : List.of(example(), example())) {
            Reader reader = index.open("morning", List.of());
            var passages = List.of("dock.1", "dock.3", "copy.1", "log.1").stream()
                    .flatMap(id -> reader.readContext(id).stream()).toList();
            assertThat(passages).extracting(Passage::passageId)
                    .containsExactly("dock.1", "dock.2", "dock.3", "copy.1", "log.1");
            assertThat(reader.search("船工 值班簿", KEYWORD)).extracting(Passage::originId)
                    .containsExactlyInAnyOrder("rumor", "hearsay", "farewell", "log-entry");
        }
    }

    @ParameterizedTest
    @EnumSource(Mode.class)
    void matchesChineseQuestionsPhrasesAndWholeEntityIdsWithKeywordFallback(Mode mode) throws IOException {
        Reader reader = example().open("morning", List.of());
        for (String query : List.of("提前熄了灯", "守灯人昨晚真的提前熄灯了吗？", "熄灯", "熄了", "昨晚 熄灯", "提前熄灯")) {
            assertThat(reader.search(query, mode)).as(query).extracting(Passage::passageId).containsExactly("dock.1");
        }
        assertThat(reader.search("遮板卡住", mode)).extracting(Passage::passageId).containsExactly("log.1");
        assertThat(reader.search("KEEPER", mode)).extracting(Passage::passageId).containsExactly("dock.1", "log.1");
        for (String query : List.of("", "  ", "？！", "keep", "这里真的有路灯吗？", "船票怎么买？")) {
            assertThat(reader.search(query, mode)).as(query).isEmpty();
        }
    }

    @Test
    void keepsOnlySelectedVisibleNotesInEachReaderIncludingReverseLinks() throws IOException {
        EvidenceIndex index = example();
        Note note = new Note("1", "旁证", "守灯人是否在场？", "start");
        Note later = new Note("2", "新证", "守灯人提到沙漏", "morning");
        var selected = new ArrayList<>(List.of(note, later, new Note("3", "未核", "守灯人沙漏", null),
                new Note("4", "未核", "守灯人沙漏", "unknown"), new Note("5", "钟声", "铜钟响了", "start")));
        Reader first = index.open("start", selected);
        Reader last = index.open("morning", selected);
        selected.clear();
        Reader empty = index.open("morning", selected);
        Reader other = index.open("start", List.of(new Note("1", "不同会话", "水位记录", "start")));

        Passage expected = new Passage("note:1", "note:1", NOTE, "旁证", "研究手记", null, note.text(), null);
        assertThat(first.readContext("note:1")).containsExactly(expected);
        assertThat(first.search("旁证", KEYWORD)).containsExactly(expected);
        assertThat(first.findRelated("dock.1", NOTE)).containsExactly(expected);
        assertThat(first.findRelated("note:1", QUEST)).extracting(Passage::passageId).containsExactly("dock.1");
        assertThat(first.findRelated("note:1", NOTE)).isEmpty();
        assertThat(first.search("沙漏", KEYWORD)).isEmpty();
        assertThat(last.search("沙漏", KEYWORD)).extracting(Passage::passageId).containsExactly("note:2");
        for (String hidden : List.of("note:2", "note:3", "note:4", "note:missing")) {
            assertThat(first.readContext(hidden)).isEmpty();
            assertThat(first.findRelated(hidden, QUEST)).isEmpty();
        }
        assertThat(empty.readContext("note:1")).isEmpty();
        assertThat(empty.findRelated("dock.1", NOTE)).isEmpty();
        assertThat(empty.search("旁证", KEYWORD)).isEmpty();
        assertThat(other.readContext("note:1")).extracting(Passage::text).containsExactly("水位记录");
        assertThat(other.findRelated("dock.1", NOTE)).isEmpty();
    }
}
