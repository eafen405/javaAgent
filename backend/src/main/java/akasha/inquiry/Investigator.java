package akasha.inquiry;

import akasha.retrieval.EvidenceIndex.Note;

import java.util.List;

interface Investigator {
    enum Outcome { answered, insufficient, clarify }
    record Paragraph(String text, List<String> passageIds) {}
    record Answer(Outcome outcome, List<Paragraph> paragraphs, String cue) {
        Answer(Outcome outcome, List<Paragraph> paragraphs) {
            this(outcome, paragraphs, null);
        }
    }

    String mode();

    default void checkAvailable() {}

    Answer investigate(String question, List<Note> selected, Evidence evidence);
}
