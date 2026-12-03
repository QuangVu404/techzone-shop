package techzone.presentation.controller;

import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import techzone.infrastructure.ImageEncoder;

@RestControllerAdvice(assignableTypes=ImageSearchController.class)
public class ImageSearchExceptionHandler {
    @ExceptionHandler(ImageEncoder.Failure.class)
    public ResponseEntity<?> image(ImageEncoder.Failure failure) {
        int status=switch(failure.code()) {
            case TOO_LARGE,TOO_MANY_PIXELS -> 413;
            case UNSUPPORTED_MEDIA -> 415;
            case EMPTY_IMAGE,INVALID_IMAGE -> 422;
            case IMAGE_SEARCH_UNAVAILABLE -> 503;
        };
        return ResponseEntity.status(status).body(Map.of("code",failure.code().name(),"textInputAvailable",true));
    }
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<?> invalid(IllegalArgumentException error) {return ResponseEntity.badRequest().body(Map.of("code","INVALID_FILTERS","textInputAvailable",true));}
    @ExceptionHandler(org.springframework.dao.DataAccessException.class)
    public ResponseEntity<?> catalogUnavailable() {
        return ResponseEntity.status(503).body(Map.of("code","IMAGE_SEARCH_UNAVAILABLE","textInputAvailable",true));
    }
}
