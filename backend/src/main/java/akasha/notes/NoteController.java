package akasha.notes;

import akasha.retrieval.EvidenceIndex.Note;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.List;

import static org.springframework.http.MediaType.APPLICATION_JSON_VALUE;

@RestController
@RequestMapping("/api/v1/notes")
class NoteController {
    private static final ObjectReader INPUT = new ObjectMapper().reader()
            .with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY, DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private final NoteService service;

    NoteController(NoteService service) {
        this.service = service;
    }

    @GetMapping
    ResponseEntity<List<Note>> list(HttpSession session, @RequestParam MultiValueMap<String, String> query) {
        List<String> ids = query.get("progressId");
        if (ids == null || ids.size() != 1) {
            throw new IllegalArgumentException();
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.list(session, ids.getFirst()));
    }

    @PostMapping(consumes = APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    Note create(HttpSession session, @RequestBody byte[] body) {
        return service.create(session, input(body));
    }

    @PutMapping(value = "/{noteId}", consumes = APPLICATION_JSON_VALUE)
    Note replace(HttpSession session, @PathVariable("noteId") String id, @RequestBody byte[] body) {
        return service.replace(session, id, input(body));
    }

    @DeleteMapping("/{noteId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(HttpSession session, @PathVariable("noteId") String id) {
        service.delete(session, id);
    }

    // textValue rejects non-string JSON values without changing Jackson settings for other endpoints.
    private static NoteService.Input input(byte[] body) {
        try {
            JsonNode node = INPUT.readTree(body);
            if (node == null || !node.isObject() || node.size() != 3) {
                throw new IllegalArgumentException();
            }
            return new NoteService.Input(node.path("title").textValue(), node.path("text").textValue(),
                    node.path("requiredProgressId").textValue());
        } catch (IOException invalidJson) {
            throw new IllegalArgumentException();
        }
    }
}
