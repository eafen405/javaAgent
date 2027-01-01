package akasha.retrieval;

import akasha.retrieval.EvidenceIndex.Passage;
import akasha.retrieval.EvidenceIndex.Reader;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static akasha.retrieval.EvidenceIndex.Mode.KEYWORD;
import static akasha.retrieval.EvidenceIndex.SourceType.BOOK;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIOException;

class SnapshotTest {
    private static final String PROGRESS = """
            [{"progressId":"z","label":"早"},{"progressId":"a","label":"晚"}]
            """;

    private ObjectNode row(String id, int position) {
        var row = JsonNodeFactory.instance.objectNode()
                .put("passageId", id).put("originId", id).put("documentId", "record")
                .put("sourceType", "BOOK").put("revision", "v1").put("title", "港口档案")
                .put("location", "索引").put("sceneId", "pier").put("branchId", "main")
                .put("position", position).put("requiredProgressId", "z").put("text", "航线更改");
        row.putArray("entities").add("harbor");
        return row;
    }

    private EvidenceIndex load(String progress, String lines) throws IOException {
        return new InMemoryEvidenceIndex(new ByteArrayInputStream(progress.getBytes(UTF_8)),
                new ByteArrayInputStream(lines.getBytes(UTF_8)));
    }

    @Test
    void filtersBeforeWindowingAndOrdersByPositionWithinTheExactBranch() throws IOException {
        List<String> lines = new ArrayList<>();
        for (int pos = 8; pos >= 0; pos--) {
            var row = row("p" + pos, pos);
            if (pos == 3 || pos == 5) {
                row.put("requiredProgressId", "a");
            }
            lines.add(row.toString());
        }
        lines.add(row("branch", 4).put("branchId", "other").toString());
        lines.add(row("scene", 4).put("sceneId", "other").toString());
        lines.add(row("document", 4).put("documentId", "other").toString());
        EvidenceIndex index = load(PROGRESS, String.join("\n", lines));
        Reader early = index.open("z", List.of());
        assertThat(early.readContext("p3")).isEmpty();
        assertThat(early.readContext("p4")).extracting(Passage::passageId)
                .containsExactly("p1", "p2", "p4", "p6", "p7");
        assertThat(index.open("a", List.of()).readContext("p4")).extracting(Passage::passageId)
                .containsExactly("p2", "p3", "p4", "p5", "p6");
    }

    @Test
    void unknownAndNullRequirementsNeverBecomeVisibleEvenAtTheLastStep() throws IOException {
        String lines = String.join("\n",
                row("known", 0).toString(),
                row("unknown", 1).put("requiredProgressId", "missing").put("text", "封存").toString(),
                row("archive", 2).putNull("requiredProgressId").put("text", "封存").toString(),
                row("other", 0).put("documentId", "other").toString());
        Reader reader = load(PROGRESS, lines).open("a", List.of());
        assertThat(reader.search("封存", KEYWORD)).isEmpty();
        assertThat(reader.readContext("known")).extracting(Passage::passageId).containsExactly("known");
        assertThat(reader.findRelated("other", BOOK)).extracting(Passage::passageId).containsExactly("known");
        for (String id : List.of("unknown", "archive")) {
            assertThat(reader.readContext(id)).isEmpty();
            assertThat(reader.findRelated(id, BOOK)).isEmpty();
        }
    }

    @Test
    void selectsBestVisibleTranscriptionBeforeLimitingDistinctOrigins() throws IOException {
        List<String> lines = new ArrayList<>();
        lines.add(row("seed", 0).put("text", "起点").toString());
        lines.add(row("future", 0).put("documentId", "later").put("requiredProgressId", "a")
                .put("originId", "g0").put("text", "航线更改").toString());
        lines.add(row("partial", 0).put("documentId", "transcript").put("originId", "g0")
                .put("text", "航线").toString());
        for (int i = 0; i < 7; i++) {
            lines.add(row("g" + i, i).put("documentId", "routes").toString());
        }
        Reader start = load(PROGRESS, String.join("\n", lines)).open("z", List.of());
        assertThat(start.search("航线更改", KEYWORD)).extracting(Passage::passageId)
                .containsExactly("g0", "g1", "g2", "g3", "g4");
        assertThat(start.findRelated("seed", BOOK)).extracting(Passage::passageId)
                .containsExactly("partial", "g1", "g2", "g3", "g4");
    }

    @Test
    void relatedPublicPassagesNeedSharedEntitiesNotJustIdenticalWording() throws IOException {
        var different = row("other", 0).put("documentId", "other");
        different.putArray("entities").add("ship");
        String lines = String.join("\n", row("seed", 0).toString(), row("same-document", 1).toString(),
                row("same-origin", 0).put("originId", "seed").put("documentId", "copy").toString(),
                different.toString());
        Reader reader = load(PROGRESS, lines).open("z", List.of());
        assertThat(reader.findRelated("seed", BOOK)).isEmpty();
        assertThat(reader.search("航线", KEYWORD)).extracting(Passage::passageId)
                .containsExactly("seed", "same-document", "other");
    }

    @Test
    void preservesAttributionAndRejectsBrokenUtf8InsteadOfReplacingQuotedText() throws IOException {
        String url = "https://example.org/record#one";
        String line = row("one", 0).put("sourceUrl", url).put("speaker", "领航员").toString();
        Reader reader = load(PROGRESS, line).open("z", List.of());
        assertThat(reader.search("领航员", KEYWORD)).containsExactly(new Passage("one", "one", BOOK,
                "港口档案", "索引", "领航员", "航线更改", url));

        byte[] broken = line.getBytes(UTF_8);
        broken[line.substring(0, line.indexOf("航线更改")).getBytes(UTF_8).length] = (byte) 0xff;
        assertThatIOException().isThrownBy(() -> new InMemoryEvidenceIndex(
                new ByteArrayInputStream(PROGRESS.getBytes(UTF_8)), new ByteArrayInputStream(broken)));
    }

    @Test
    void rejectsEmptyAmbiguousOrMalformedProgressTables() {
        for (String table : List.of("", "[]", "{}", PROGRESS + "[]",
                """
                [{"progressId":"z","label":"早"},{"progressId":"z","label":"晚"}]
                """,
                """
                [{"progressId":"a","progressId":"z","label":"早"}]
                """,
                """
                [{"progressId":1,"label":"早"}]
                """)) {
            assertThatIOException().isThrownBy(() -> load(table, ""));
        }
    }

    @Test
    void rejectsForgedNotesInvalidUrlsAndMalformedRecordsWithoutEchoingContent() {
        var missing = row("missing", 1);
        missing.remove("requiredProgressId");
        var duplicateEntity = row("entity", 1);
        duplicateEntity.putArray("entities").add("harbor").add("harbor");
        String valid = row("one", 0).toString();
        String second = row("two", 1).put("text", "封存原文").toString();
        for (String invalid : List.of(
                row("note:1", 1).toString(), row("two", 1).put("originId", "note:1").toString(),
                row("two", 1).put("sourceType", "NOTE").toString(),
                row("two", 1).put("sourceUrl", "javascript:alert(1)").toString(),
                row("two", 1).put("sourceUrl", "https:///missing-host").toString(),
                row("two", 1).put("position", -1).toString(), row("two", 1).put("position", 1.5).toString(),
                row("two", 1).put("requiredProgressId", false).toString(),
                row("two", 1).put("entities", "harbor").toString(), duplicateEntity.toString(),
                row("two", 1).put("unknownField", "封存原文").toString(), missing.toString(),
                row("two", 1).put("text", " ").toString(),
                row("one", 1).toString(), row("two", 0).toString(),
                second + " {}", second.replaceFirst("\\{", "{\"requiredProgressId\":\"a\","), "{封存原文")) {
            assertThatIOException().as(invalid).isThrownBy(() -> load(PROGRESS, valid + "\n" + invalid))
                    .withMessageNotContaining("封存原文").withNoCause();
        }
    }
}
