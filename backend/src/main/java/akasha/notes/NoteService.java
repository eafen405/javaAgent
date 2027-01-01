package akasha.notes;

import akasha.retrieval.EvidenceIndex;
import akasha.retrieval.EvidenceIndex.Note;
import jakarta.servlet.http.HttpSession;
import org.springframework.stereotype.Service;
import org.springframework.web.util.WebUtils;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Pattern;

@Service
public class NoteService {
    public static class Unavailable extends RuntimeException {}

    private static final String ATTRIBUTE = NoteService.class.getName() + ".notes";
    private static final Pattern CONTENT = Pattern.compile("[^\\s\\uFEFF]", Pattern.UNICODE_CHARACTER_CLASS);
    private final EvidenceIndex index;

    public NoteService(EvidenceIndex index) {
        this.index = index;
    }

    record Input(String title, String text, String requiredProgressId) {
        Input {
            requireContent(title);
            requireContent(text);
            if (title.codePointCount(0, title.length()) > 100 || text.codePointCount(0, text.length()) > 4000) {
                throw new IllegalArgumentException();
            }
        }

        Note toNote(String id) {
            return new Note(id, title, text, requiredProgressId);
        }
    }

    List<Note> list(HttpSession session, String progressId) {
        Set<String> visible = visibleProgress(progressId);
        return withNotes(session, notes -> notes.values().stream()
                .filter(note -> visible.contains(note.requiredProgressId())).toList());
    }

    public List<Note> select(HttpSession session, String progressId, List<String> noteIds) {
        Set<String> visible = visibleProgress(progressId);
        if (noteIds == null) {
            throw new IllegalArgumentException();
        }
        Set<String> ids = new LinkedHashSet<>();
        for (String id : noteIds) {
            requireContent(id);
            if (!ids.add(id)) {
                throw new IllegalArgumentException();
            }
        }
        if (ids.isEmpty()) {
            return List.of();
        }
        return withNotes(session, notes -> ids.stream().map(id -> {
            Note note = notes.get(id);
            if (note == null || !visible.contains(note.requiredProgressId())) {
                throw new Unavailable();
            }
            return note;
        }).toList());
    }

    Note create(HttpSession session, Input input) {
        visibleProgress(input.requiredProgressId());
        Note note = input.toNote(UUID.randomUUID().toString());
        return withNotes(session, notes -> {
            notes.put(note.noteId(), note);
            return note;
        });
    }

    Note replace(HttpSession session, String id, Input input) {
        requireContent(id);
        visibleProgress(input.requiredProgressId());
        Note note = input.toNote(id);
        return withNotes(session, notes -> {
            if (notes.replace(id, note) == null) {
                throw new Unavailable();
            }
            return note;
        });
    }

    void delete(HttpSession session, String id) {
        requireContent(id);
        if (withNotes(session, notes -> notes.remove(id)) == null) {
            throw new Unavailable();
        }
    }

    private static void requireContent(String value) {
        if (value == null || !CONTENT.matcher(value).find()) {
            throw new IllegalArgumentException();
        }
    }

    private Set<String> visibleProgress(String progressId) {
        requireContent(progressId);
        Set<String> visible = new HashSet<>();
        for (var progress : index.progress()) {
            visible.add(progress.progressId());
            if (progressId.equals(progress.progressId())) {
                return visible;
            }
        }
        throw new IllegalArgumentException();
    }

    private static final class Notebook {
        final Map<String, Note> notes = new LinkedHashMap<>();
    }

    // Hold the same lock for first use, mutations and multi-note snapshots.
    private static <T> T withNotes(HttpSession session, Function<Map<String, Note>, T> action) {
        synchronized (WebUtils.getSessionMutex(session)) {
            Notebook notebook = (Notebook) session.getAttribute(ATTRIBUTE);
            if (notebook == null) {
                notebook = new Notebook();
                session.setAttribute(ATTRIBUTE, notebook);
            }
            return action.apply(notebook.notes);
        }
    }
}
