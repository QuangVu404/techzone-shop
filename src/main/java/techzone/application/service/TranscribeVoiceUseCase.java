package techzone.application.service;

import java.io.InputStream;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import techzone.infrastructure.SpeechRecognizer;
import techzone.infrastructure.VoiceAudioStore;

/** SD10: no database transaction, retrieval, persistence or automatic query submission. */
@Service
public class TranscribeVoiceUseCase {
    private final SpeechRecognizer recognizer;
    private final VoiceAudioStore audioStore;
    private final boolean enabled;

    public TranscribeVoiceUseCase(SpeechRecognizer recognizer, VoiceAudioStore audioStore,
                                 @Value("${techzone.voice.enabled:false}") boolean enabled) {
        this.recognizer=recognizer;this.audioStore=audioStore;this.enabled=enabled;
    }
    public SpeechRecognizer.Transcription execute(InputStream audio) {
        if(!enabled) throw new SpeechRecognizer.Failure(SpeechRecognizer.Code.ASR_UNAVAILABLE);
        try(var staged=audioStore.stage(audio)) {return recognizer.transcribe(staged.path());}
    }
}
