package techzone.infrastructure;

import java.nio.file.Path;

/** SD11 image-only port; neither semantic text ranking nor compatibility evidence. */
public interface ImageEncoder {
    Metadata metadata();
    Encoded encode(Path image);
    record Metadata(String modelId,String revision,String modelFingerprint,String recipe,int dimensions) { }
    record Encoded(Metadata metadata,double[] vector) { }
    enum Code { EMPTY_IMAGE, TOO_LARGE, TOO_MANY_PIXELS, UNSUPPORTED_MEDIA, INVALID_IMAGE, IMAGE_SEARCH_UNAVAILABLE }
    class Failure extends RuntimeException {
        private final Code code;
        public Failure(Code code) {super(code.name());this.code=code;}
        public Code code() {return code;}
    }
}
