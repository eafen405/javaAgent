package akasha.notes;

import akasha.retrieval.EvidenceIndex;
import akasha.retrieval.EvidenceIndex.Note;
import akasha.retrieval.EvidenceIndex.Progress;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.List;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class NoteControllerTest {
    private static final String NOTES = "/api/v1/notes";
    private static final String ITEM = NOTES + "/{noteId}";
    private static final String EARLY = """
            {"title":"dock","text":"first","requiredProgressId":"start"}
            """;
    private static final String LATE = """
            {"title":"log","text":"second","requiredProgressId":"morning"}
            """;
    private final MockHttpSession owner = new MockHttpSession();
    private final ObjectMapper mapper = new ObjectMapper();
    private NoteService service;
    private MockMvc web;

    @BeforeEach
    void setup() {
        @RestControllerAdvice
        class TestErrors {
            @ExceptionHandler(IllegalArgumentException.class)
            @ResponseStatus(HttpStatus.BAD_REQUEST)
            void invalid() {}

            @ExceptionHandler(NoteService.Unavailable.class)
            @ResponseStatus(HttpStatus.NOT_FOUND)
            void unavailable() {}
        }
        var index = mock(EvidenceIndex.class);
        when(index.progress()).thenReturn(List.of(new Progress("start", "Prologue"), new Progress("morning", "Chapter")));
        service = new NoteService(index);
        web = MockMvcBuilders.standaloneSetup(new NoteController(service)).setControllerAdvice(new TestErrors()).build();
    }

    @Test
    void replacementChangesVisibilityForBothListAndSelectionAndDeleteIsFinal() throws Exception {
        Note note = create(EARLY);
        String id = note.noteId();
        assertThat(id).isNotBlank();
        assertThat(note).isEqualTo(new Note(id, "dock", "first", "start"));
        web.perform(get(NOTES).session(owner).param("progressId", "start"))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().json(mapper.writeValueAsString(List.of(note))));
        Note updated = new Note(id, "log", "second", "morning");
        web.perform(put(ITEM, id).session(owner).contentType(APPLICATION_JSON).content(LATE))
                .andExpect(status().isOk()).andExpect(content().json(mapper.writeValueAsString(updated)));
        web.perform(get(NOTES).session(owner).param("progressId", "start"))
                .andExpect(status().isOk()).andExpect(content().json("[]"));
        assertThatThrownBy(() -> service.select(owner, "start", List.of(id)))
                .isExactlyInstanceOf(NoteService.Unavailable.class);
        web.perform(get(NOTES).session(owner).param("progressId", "morning"))
                .andExpect(status().isOk()).andExpect(content().json(mapper.writeValueAsString(List.of(updated))));
        assertThat(service.select(owner, "morning", List.of(id))).containsExactly(updated);
        web.perform(delete(ITEM, id).session(owner)).andExpect(status().isNoContent()).andExpect(content().string(""));
        assertUnavailable(owner, id);
    }

    @Test
    void otherSessionsCannotListSelectOrMutateNotes() throws Exception {
        Note note = create(EARLY);
        assertUnavailable(new MockHttpSession(), note.noteId());
        assertThat(service.list(owner, "morning")).containsExactly(note);
    }

    @Test
    void listRequiresOneKnownProgress() throws Exception {
        web.perform(get(NOTES)).andExpect(status().isBadRequest());
        web.perform(get(NOTES).param("progressId", "start", "morning")).andExpect(status().isBadRequest());
        web.perform(get(NOTES).param("progressId", " ")).andExpect(status().isBadRequest());
        web.perform(get(NOTES).param("progressId", "missing")).andExpect(status().isBadRequest());
    }

    @Test
    void countsUnicodeCodePointsAndRejectsInvalidWritesWithoutMutation() throws Exception {
        String title = "\uD840\uDC00".repeat(100);
        String text = "a".repeat(4000);
        Note original = create(EARLY.replace("dock", title).replace("first", text));
        assertThat(original.title()).isEqualTo(title);
        assertThat(original.text()).isEqualTo(text);
        for (String invalid : List.of("", "null", "[]", "{", "{}", EARLY + "{}",
                EARLY.replace("dock", "\u3000"), EARLY.replace("first", "  "),
                EARLY.replace("dock", title + "!"), EARLY.replace("first", text + "!"),
                EARLY.replace("\"dock\"", "123"), EARLY.replace("\"first\"", "false"),
                EARLY.replace("\"start\"", "null"), EARLY.replace("start", "missing"),
                EARLY.replace("{", "{\"title\":\"extra\","), EARLY.replace("{", "{\"noteId\":\"fake\","))) {
            web.perform(post(NOTES).session(owner).contentType(APPLICATION_JSON).content(invalid))
                    .andExpect(status().isBadRequest());
            web.perform(put(ITEM, original.noteId()).session(owner).contentType(APPLICATION_JSON).content(invalid))
                    .andExpect(status().isBadRequest());
        }
        assertThat(service.list(owner, "morning")).containsExactly(original);
    }

    private void assertUnavailable(MockHttpSession session, String id) throws Exception {
        web.perform(get(NOTES).session(session).param("progressId", "morning"))
                .andExpect(status().isOk()).andExpect(content().json("[]"));
        assertThatThrownBy(() -> service.select(session, "morning", List.of(id)))
                .isExactlyInstanceOf(NoteService.Unavailable.class);
        web.perform(put(ITEM, id).session(session).contentType(APPLICATION_JSON).content(LATE))
                .andExpect(status().isNotFound());
        web.perform(delete(ITEM, id).session(session)).andExpect(status().isNotFound());
    }

    private Note create(String body) throws Exception {
        var response = web.perform(post(NOTES).session(owner).contentType(APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andReturn().getResponse();
        return mapper.readValue(response.getContentAsByteArray(), Note.class);
    }
}
