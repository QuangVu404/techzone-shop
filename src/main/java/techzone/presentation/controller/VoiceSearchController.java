package techzone.presentation.controller;

import java.io.IOException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import techzone.application.service.TranscribeVoiceUseCase;
import techzone.infrastructure.SpeechRecognizer;

@RestController
public class VoiceSearchController {
    private final TranscribeVoiceUseCase transcription;
    public VoiceSearchController(TranscribeVoiceUseCase transcription) {this.transcription=transcription;}

    @PostMapping(value="/api/products/search/voice/transcriptions",consumes="multipart/form-data")
    public Response transcribe(@RequestPart("audio") MultipartFile audio) {
        try(var input=audio.getInputStream()) {return new Response(transcription.execute(input),true,255);}
        catch(IOException e) {throw new SpeechRecognizer.Failure(SpeechRecognizer.Code.INVALID_AUDIO);}
    }
    public record Response(SpeechRecognizer.Transcription transcription, boolean requiresConfirmation, int maxQueryChars) { }
}
