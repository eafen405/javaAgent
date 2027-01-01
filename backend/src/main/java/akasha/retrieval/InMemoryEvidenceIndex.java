package akasha.retrieval;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.ToIntFunction;
import java.util.stream.Stream;

/** Immutable public snapshot. Only the inquiry reader holds the selected notes. */
public final class InMemoryEvidenceIndex implements EvidenceIndex {
    private final Snapshot snapshot;

    /** Reads both UTF-8 streams eagerly. The caller owns the streams. */
    public InMemoryEvidenceIndex(InputStream progress, InputStream passages) throws IOException {
        snapshot = Snapshot.load(progress, passages);
    }

    @Override
    public List<Progress> progress() {
        return snapshot.progress();
    }

    @Override
    public Reader open(String progressId, List<Note> selectedNotes) {
        Integer rank = snapshot.rank(progressId);
        if (rank == null) {
            throw new IllegalArgumentException("Unknown progress");
        }
        return new Inquiry(rank, selectedNotes);
    }

    private final class Inquiry implements Reader {
        private final int rank;
        private final Map<String, Snapshot.Entry> notes = new LinkedHashMap<>();

        Inquiry(int rank, List<Note> selectedNotes) {
            this.rank = rank;
            for (Note note : selectedNotes) {
                Integer required = snapshot.rank(note.requiredProgressId());
                if (required != null && required <= rank) {
                    String id = "note:" + note.noteId();
                    Passage passage = new Passage(id, id, SourceType.NOTE, note.title(), "研究手记",
                            null, note.text(), null);
                    notes.put(id, new Snapshot.Entry(passage, new Snapshot.Scene(id, id, id), 0, required, Set.of()));
                }
            }
        }

        private Snapshot.Entry visible(String id) {
            Snapshot.Entry entry = notes.getOrDefault(id, snapshot.entries().get(id));
            return entry != null && entry.required() <= rank ? entry : null;
        }

        @Override
        public List<Passage> search(String query, Mode mode) {
            // SEMANTIC and HYBRID deliberately fall back to keyword retrieval without embeddings.
            Keywords keywords = Keywords.query(query);
            return keywords.isEmpty() ? List.of() : bestMatches(entry -> keywords.score(entry.keywords()));
        }

        @Override
        public List<Passage> readContext(String passageId) {
            Snapshot.Entry target = visible(passageId);
            if (target == null) {
                return List.of();
            }
            if (target.passage().sourceType() == SourceType.NOTE) {
                return List.of(target.passage());
            }
            var scene = snapshot.scenes().get(target.scene()).stream()
                    .filter(entry -> entry.required() <= rank).toList();
            int index = scene.indexOf(target);
            return scene.subList(Math.max(0, index - 2), Math.min(scene.size(), index + 3))
                    .stream().map(Snapshot.Entry::passage).toList();
        }

        @Override
        public List<Passage> findRelated(String passageId, SourceType sourceType) {
            Snapshot.Entry target = visible(passageId);
            if (target == null) {
                return List.of();
            }
            return bestMatches(entry -> {
                Passage candidate = entry.passage();
                if (candidate.sourceType() != sourceType
                        || entry.scene().documentId().equals(target.scene().documentId())
                        || candidate.originId().equals(target.passage().originId())) {
                    return 0;
                }
                if (sourceType == SourceType.NOTE || target.passage().sourceType() == SourceType.NOTE) {
                    return target.keywords().overlap(entry.keywords());
                }
                return (int) target.entities().stream().filter(entry.entities()::contains).count();
            });
        }

        private List<Passage> bestMatches(ToIntFunction<Snapshot.Entry> score) {
            record Match(Passage passage, int score) {}
            var matches = new ArrayList<Match>();
            Stream.concat(snapshot.entries().values().stream(), notes.values().stream())
                    .filter(entry -> entry.required() <= rank)
                    .forEach(entry -> {
                        int points = score.applyAsInt(entry);
                        if (points > 0) {
                            matches.add(new Match(entry.passage(), points));
                        }
                    });
            // Stable sorting preserves snapshot order for equally relevant transcriptions.
            matches.sort(Comparator.comparingInt(Match::score).reversed());
            Map<String, Passage> groups = new LinkedHashMap<>();
            for (Match match : matches) {
                groups.putIfAbsent(match.passage().originId(), match.passage());
                if (groups.size() == 5) {
                    break;
                }
            }
            return List.copyOf(groups.values());
        }
    }
}
