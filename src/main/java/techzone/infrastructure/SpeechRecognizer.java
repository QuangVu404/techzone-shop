package techzone.infrastructure;

import java.nio.file.Path;

/** SD10 port. Recognition returns editable text, never catalogue results. */
public interface SpeechRecognizer {
    Transcription transcribe(Path audio);

    record Transcription(String transcript, String language, double durationSeconds,
                         String modelId, String revision, String modelFingerprint, String recipe) { }

    enum Code { EMPTY_AUDIO, TOO_LARGE, AUDIO_TOO_LONG, UNSUPPORTED_MEDIA, INVALID_AUDIO, NO_SPEECH, ASR_UNAVAILABLE }

    class Failure extends RuntimeException {
        private final Code code;
        public Failure(Code code) { super(code.name()); this.code=code; }
        public Code code() { return code; }
    }
}
