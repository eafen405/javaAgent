package akasha.notes;

import akasha.retrieval.EvidenceIndex;
import akasha.retrieval.EvidenceIndex.Note;
import akasha.retrieval.EvidenceIndex.Progress;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class NoteServiceTest {
    private final EvidenceIndex index = mock(EvidenceIndex.class);
    private final NoteService service = new NoteService(index);
    private final MockHttpSession session = new MockHttpSession();
    private final NoteService.Input early = new NoteService.Input("dock", "first", "start");
    private final NoteService.Input late = new NoteService.Input("log", "second", "morning");

    @BeforeEach
    void progress() {
        when(index.progress()).thenReturn(List.of(new Progress("start", "Prologue"), new Progress("morning", "Chapter")));
    }

    @Test
    void validatesProgressEvenWithoutConsentAndChecksAllIdsBeforeLookingUpNotes() {
        service.create(session, early);
        assertThat(service.select(session, "start", List.of())).isEmpty();
        assertThatIllegalArgumentException().isThrownBy(() -> service.select(session, "unknown", List.of()));
        assertThatIllegalArgumentException().isThrownBy(() -> service.select(session, null, List.of()));
        assertThatIllegalArgumentException().isThrownBy(() -> service.select(session, "start", null));
        for (var ids : List.of(List.of("missing", "missing"), List.of("missing", " "),
                List.of(""), Arrays.asList("missing", null))) {
            assertThatIllegalArgumentException().isThrownBy(() -> service.select(session, "start", ids));
        }
    }

    @Test
    void selectionIsExplicitOrderedAndAllOrNothing() {
        Note first = service.create(session, early);
        Note second = service.create(session, late);
        String foreign = service.create(new MockHttpSession(), early).noteId();
        var ids = List.of(second.noteId(), first.noteId());
        assertThat(service.select(session, "morning", ids)).containsExactly(second, first);
        assertThat(service.select(session, "morning", List.of(first.noteId()))).containsExactly(first);
        assertThat(service.select(session, "morning", List.of())).isEmpty();
        for (String denied : List.of(second.noteId(), foreign, "missing")) {
            assertThatThrownBy(() -> service.select(session, "start", List.of(first.noteId(), denied)))
                    .isExactlyInstanceOf(NoteService.Unavailable.class);
        }
        service.delete(session, second.noteId());
        assertThatThrownBy(() -> service.select(session, "morning", ids))
                .isExactlyInstanceOf(NoteService.Unavailable.class);
        verify(index, never()).open(any(), any());
    }

    @Test
    void removedProgressFailsClosedForListAndSelection() {
        Note note = service.create(session, early);
        when(index.progress()).thenReturn(List.of(new Progress("morning", "Chapter")));
        assertThat(service.list(session, "morning")).isEmpty();
        assertThatThrownBy(() -> service.select(session, "morning", List.of(note.noteId())))
                .isExactlyInstanceOf(NoteService.Unavailable.class);
    }

    @Test
    void concurrentFirstWritesShareOneNotebook() throws Exception {
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(8)) {
            var writes = IntStream.range(0, 64).mapToObj(i -> pool.submit(() -> {
                start.await();
                return service.create(session, early).noteId();
            })).toList();
            start.countDown();
            for (var write : writes) {
                String id = write.get();
                assertThat(service.select(session, "start", List.of(id))).extracting(Note::noteId).containsExactly(id);
            }
        }
        assertThat(service.list(session, "start")).extracting(Note::noteId).hasSize(64).doesNotHaveDuplicates();
    }
}
