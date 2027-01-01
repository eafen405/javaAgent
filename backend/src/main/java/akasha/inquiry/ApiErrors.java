package akasha.inquiry;

import akasha.notes.NoteService;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
class ApiErrors {
    record Problem(String code, String message) {}

    static final Problem MODEL = new Problem("MODEL_UNAVAILABLE", "查证模型暂时不可用，请稍后重试。");
    static final Problem SEARCH = new Problem("SEARCH_UNAVAILABLE", "资料检索暂时不可用，请稍后重试。");
    static final Problem INTERNAL = new Problem("INTERNAL_ERROR", "查证未能完成，请重试。");

    static class ModelUnavailable extends RuntimeException {}
    static class PassageUnavailable extends RuntimeException {}

    @ExceptionHandler({IllegalArgumentException.class, MethodArgumentNotValidException.class,
            HttpMessageNotReadableException.class, MissingServletRequestParameterException.class})
    ResponseEntity<Problem> invalid() {
        return ResponseEntity.badRequest().body(new Problem("INVALID_REQUEST", "请检查输入内容和剧情进度。"));
    }

    @ExceptionHandler({NoteService.Unavailable.class, PassageUnavailable.class})
    ResponseEntity<Problem> unavailable() {
        return ResponseEntity.status(404).body(new Problem("NOT_FOUND", "资料不可用。"));
    }

    @ExceptionHandler(ModelUnavailable.class)
    ResponseEntity<Problem> model() {
        return ResponseEntity.status(503).body(MODEL);
    }

    @ExceptionHandler(IllegalStateException.class)
    ResponseEntity<Problem> search() {
        return ResponseEntity.status(503).body(SEARCH);
    }
}
