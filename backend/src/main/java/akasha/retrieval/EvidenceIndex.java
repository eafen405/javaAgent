package akasha.retrieval;

import java.util.List;

/** One reader per inquiry. Only the reader's three methods are exposed as tools. */
public interface EvidenceIndex {
    List<Progress> progress();

    Reader open(String progressId, List<Note> selectedNotes);

    interface Reader {
        List<Passage> search(String query, Mode mode);

        List<Passage> readContext(String passageId);

        List<Passage> findRelated(String passageId, SourceType sourceType);
    }

    enum Mode { KEYWORD, SEMANTIC, HYBRID }

    enum SourceType { QUEST, CHARACTER, BOOK, ARTIFACT, WEAPON, MAP, NOTE }

    record Progress(String progressId, String label) {}

    record Note(String noteId, String title, String text, String requiredProgressId) {}

    record Passage(String passageId, String originId, SourceType sourceType,
                   String title, String location, String speaker, String text, String sourceUrl) {}
}
