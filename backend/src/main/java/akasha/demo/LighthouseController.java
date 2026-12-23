package akasha.demo;

import akasha.retrieval.EvidenceIndex.Progress;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import static java.nio.charset.StandardCharsets.UTF_8;

/** Replays the published contract examples only. No model calls or database access. */
@Profile("demo")
@RestController
@RequestMapping("/api/v1")
class LighthouseController {
    record Question(@NotBlank @Size(max = 2000) String question,
                    @NotBlank String progressId, List<String> noteIds) {}
    record Problem(String code, String message) {}

    private final List<Progress> progress;
    private final String question;
    private final Map<String, String> answers;
    private final String clarify;

    LighthouseController(ObjectMapper mapper) throws IOException {
        progress = List.of(mapper.readValue(example("progress.json"), Progress[].class));
        question = mapper.readValue(example("question.json"), Question.class).question();
        answers = Map.of("start", example("prologue.sse"), "morning", example("answer.sse"));
        clarify = example("clarify.sse");
    }

    private static String example(String file) throws IOException {
        return new ClassPathResource("examples/" + file).getContentAsString(UTF_8);
    }

    @GetMapping("/progress")
    List<Progress> progress() {
        return progress;
    }

    @PostMapping("/inquiries")
    ResponseEntity<StreamingResponseBody> investigate(@Valid @RequestBody Question input) {
        String answer = answers.get(input.progressId());
        if (answer == null) {
            throw new IllegalArgumentException();
        }
        if (input.noteIds() != null && !input.noteIds().isEmpty()) {
            throw new NoteUnavailable();
        }
        String events = question.equals(input.question().strip()) ? answer : clarify;
        return ResponseEntity.ok().contentType(MediaType.TEXT_EVENT_STREAM)
                .cacheControl(CacheControl.noStore()).body(out -> {
                    for (String event : events.split("\n\n")) {
                        out.write((event + "\n\n").getBytes(UTF_8));
                        out.flush();
                    }
                });
    }

    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class,
            IllegalArgumentException.class})
    ResponseEntity<Problem> invalid() {
        return ResponseEntity.badRequest().body(new Problem("INVALID_REQUEST", "请检查问题和剧情进度。"));
    }

    private static class NoteUnavailable extends RuntimeException {}

    @ExceptionHandler(NoteUnavailable.class)
    ResponseEntity<Problem> unavailable() {
        return ResponseEntity.status(404).body(new Problem("NOT_FOUND", "手记不可用。"));
    }
}
