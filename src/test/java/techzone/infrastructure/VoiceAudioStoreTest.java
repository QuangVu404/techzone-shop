package techzone.infrastructure;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.io.*;
import java.nio.file.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import techzone.application.service.TranscribeVoiceUseCase;

class VoiceAudioStoreTest {
    @TempDir Path directory;
    byte[] wav="RIFF0000WAVEdata".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
    VoiceAudioStore store() {return new VoiceAudioStore(directory.toString(),64);}
    void empty() throws IOException {try(var files=Files.list(directory)) {assertThat(files).isEmpty();}}
    void fails(SpeechRecognizer.Code code,ThrowingCallable action) {assertThatThrownBy(action).isInstanceOfSatisfying(SpeechRecognizer.Failure.class,e->assertThat(e.code()).isEqualTo(code));}
    interface ThrowingCallable extends org.assertj.core.api.ThrowableAssert.ThrowingCallable { }

    @Test void usesActualSignatureAndDeletesSuccessfulStaging() throws Exception {
        try(var file=store().stage(new ByteArrayInputStream(wav))) {assertThat(Files.readAllBytes(file.path())).isEqualTo(wav);}
        empty();
    }
    @Test void rejectsEmptyOrDisguisedMediaWithoutLeakingFiles() throws Exception {
        fails(SpeechRecognizer.Code.EMPTY_AUDIO,()->store().stage(new ByteArrayInputStream(new byte[0])));
        fails(SpeechRecognizer.Code.UNSUPPORTED_MEDIA,()->store().stage(new ByteArrayInputStream("<script>audio</script>".getBytes())));empty();
    }
    @Test void countsActualBytesAndDeletesOversizedFileWithValidHeader() throws Exception {
        byte[] bytes=new byte[65];System.arraycopy(wav,0,bytes,0,wav.length);
        fails(SpeechRecognizer.Code.TOO_LARGE,()->store().stage(new ByteArrayInputStream(bytes)));empty();
    }
    @Test void interruptedUploadDeletesPartialFileEvenWithValidHeader() throws Exception {
        InputStream input=new InputStream() {
            int index;
            public int read() throws IOException {if(index==wav.length)throw new IOException("upload interrupted");return wav[index++];}
            public int read(byte[] b,int off,int len) throws IOException {if(index>0)throw new IOException("upload interrupted");System.arraycopy(wav,0,b,off,wav.length);index=wav.length;return wav.length;}
        };
        fails(SpeechRecognizer.Code.ASR_UNAVAILABLE,()->store().stage(input));empty();
    }
    @Test void useCaseDeletesStagedAudioOnRecognitionFailure() throws Exception {
        var recognizer=mock(SpeechRecognizer.class);
        when(recognizer.transcribe(any())).thenAnswer(call->{assertThat(Files.exists(call.getArgument(0,Path.class))).isTrue();throw new SpeechRecognizer.Failure(SpeechRecognizer.Code.ASR_UNAVAILABLE);});
        var useCase=new TranscribeVoiceUseCase(recognizer,store(),true);
        fails(SpeechRecognizer.Code.ASR_UNAVAILABLE,()->useCase.execute(new ByteArrayInputStream(wav)));empty();
    }
    @Test void disabledFeatureDoesNotCallAsrOrStageAudio() throws Exception {
        var recognizer=mock(SpeechRecognizer.class);
        fails(SpeechRecognizer.Code.ASR_UNAVAILABLE,()->new TranscribeVoiceUseCase(recognizer,store(),false).execute(new ByteArrayInputStream(wav)));
        verifyNoInteractions(recognizer);empty();
    }
}
