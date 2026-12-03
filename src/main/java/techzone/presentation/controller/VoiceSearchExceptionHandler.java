package techzone.presentation.controller;

import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.*;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import techzone.infrastructure.SpeechRecognizer;

// Multipart parsing may fail before Spring resolves the controller; keep these handlers global.
// All other catalogue/business exceptions retain their existing controller-scoped advice.
@RestControllerAdvice
public class VoiceSearchExceptionHandler {
    @ExceptionHandler(SpeechRecognizer.Failure.class)
    public ResponseEntity<?> recognition(SpeechRecognizer.Failure failure) {
        int status=switch(failure.code()) {
            case TOO_LARGE, AUDIO_TOO_LONG -> 413;
            case UNSUPPORTED_MEDIA -> 415;
            case EMPTY_AUDIO, INVALID_AUDIO, NO_SPEECH -> 422;
            case ASR_UNAVAILABLE -> 503;
        };
        return error(status,failure.code().name());
    }
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<?> tooLarge() {return error(413,"TOO_LARGE");}
    @ExceptionHandler(MissingServletRequestPartException.class)
    public ResponseEntity<?> missing(MissingServletRequestPartException missing) {
        return error(400,"image".equals(missing.getRequestPartName())?"MISSING_IMAGE":"MISSING_AUDIO");
    }
    @ExceptionHandler(MultipartException.class)
    public ResponseEntity<?> malformed() {return error(400,"INVALID_MULTIPART");}
    private ResponseEntity<?> error(int status,String code) {
        return ResponseEntity.status(status).body(Map.of("code",code,"textInputAvailable",true));
    }
}
