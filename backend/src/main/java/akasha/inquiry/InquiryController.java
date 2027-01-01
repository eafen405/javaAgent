package akasha.inquiry;

import akasha.SnapshotConfiguration;
import akasha.notes.NoteService;
import akasha.retrieval.EvidenceIndex;
import akasha.retrieval.EvidenceIndex.Passage;
import akasha.retrieval.EvidenceIndex.Progress;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.UncheckedIOException;
import java.util.List;
import java.util.concurrent.CancellationException;

@RestController
@RequestMapping("/api/v1")
class InquiryController {
    record Question(@NotBlank @Size(max = 2000) String question, @NotBlank String progressId,
                    @JsonSetter(nulls = Nulls.AS_EMPTY) List<@NotBlank String> noteIds) {}

    private final EvidenceIndex index;
    private final NoteService notes;
    private final Investigator investigator;
    private final ObjectMapper mapper;
    private final SnapshotConfiguration snapshot;

    InquiryController(EvidenceIndex index, NoteService notes, Investigator investigator, ObjectMapper mapper,
                      SnapshotConfiguration snapshot) {
        this.index = index;
        this.notes = notes;
        this.investigator = investigator;
        this.mapper = mapper;
        this.snapshot = snapshot;
    }

    @GetMapping("/progress")
    ResponseEntity<List<Progress>> progress(HttpSession session) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header("X-Akasha-Mode", investigator.mode())
                .header("X-Akasha-Corpus", snapshot.lighthouse() ? "lighthouse" : "custom").body(index.progress());
    }

    @GetMapping("/passages/{passageId}")
    ResponseEntity<List<Passage>> context(@PathVariable String passageId, @RequestParam String progressId) {
        var passages = index.open(progressId, List.of()).readContext(passageId);
        if (passages.isEmpty()) throw new ApiErrors.PassageUnavailable();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(passages);
    }

    @PostMapping("/inquiries")
    ResponseEntity<StreamingResponseBody> investigate(@Valid @RequestBody Question input, HttpSession session) {
        var selected = notes.select(session, input.progressId(), input.noteIds());
        var reader = index.open(input.progressId(), selected);
        investigator.checkAvailable();
        return ResponseEntity.ok().contentType(MediaType.TEXT_EVENT_STREAM)
                .cacheControl(CacheControl.noStore()).body(output -> {
                    var events = new Events(mapper, output);
                    var evidence = new Evidence(reader, events);
                    try {
                        var answer = investigator.investigate(input.question(), selected, evidence);
                        evidence.publish(answer);
                    } catch (UncheckedIOException | CancellationException disconnected) {
                        // The client went away; do not try to write another frame or start another round.
                    } catch (ApiErrors.ModelUnavailable e) {
                        events.send("error", ApiErrors.MODEL);
                    } catch (IllegalStateException e) {
                        events.send("error", ApiErrors.SEARCH);
                    } catch (RuntimeException e) {
                        events.send("error", ApiErrors.INTERNAL);
                    }
                });
    }
}
