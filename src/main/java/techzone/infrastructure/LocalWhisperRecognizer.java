package techzone.infrastructure;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Bounded loopback adapter for the pinned local faster-whisper worker. */
@Component
public class LocalWhisperRecognizer implements SpeechRecognizer {
    public static final String MODEL="Systran/faster-whisper-small";
    public static final String REVISION="536b0662742c02347bc0e980a01041f333bce120";
    public static final String RECIPE="vi-int8-beam5-vad-v1";
    private final ObjectMapper json;
    private final URI endpoint;
    private final HttpClient http;
    private final long timeout;
    private final double maxSeconds;

    public LocalWhisperRecognizer(ObjectMapper json,
            @Value("${techzone.voice.endpoint:http://127.0.0.1:8092}") String endpoint,
            @Value("${techzone.voice.timeout-ms:50000}") long timeout,
            @Value("${techzone.voice.max-seconds:30}") double maxSeconds) {
        this.json=json;this.endpoint=URI.create(endpoint);this.timeout=timeout;this.maxSeconds=maxSeconds;
        if(!"http".equals(this.endpoint.getScheme()) || !Set.of("127.0.0.1","localhost","[::1]","voice").contains(this.endpoint.getHost())
                || this.endpoint.getUserInfo()!=null || this.endpoint.getQuery()!=null || this.endpoint.getFragment()!=null
                || !Set.of("","/").contains(this.endpoint.getPath()) || timeout<1 || timeout>125000
                || !Double.isFinite(maxSeconds) || maxSeconds<=0 || maxSeconds>30)
            throw new IllegalArgumentException("ASR requires loopback HTTP origin and bounded positive limits");
        http=HttpClient.newBuilder().connectTimeout(Duration.ofMillis(Math.min(timeout,1000))).build();
    }

    @Override public Transcription transcribe(Path audio) {
        try {
            // Close the file before asynchronous HTTP. An early busy response can cancel
            // ofFile's publisher before it releases its Windows handle.
            byte[] payload;
            try(var input=java.nio.file.Files.newInputStream(audio)) {
                payload=input.readNBytes((int)VoiceAudioStore.MAX_BYTES+1);
            }
            if(payload.length>VoiceAudioStore.MAX_BYTES)throw new Failure(Code.TOO_LARGE);
            var request=HttpRequest.newBuilder(endpoint.resolve("/transcribe")).timeout(Duration.ofMillis(timeout))
                    .header("Content-Type","application/octet-stream").POST(HttpRequest.BodyPublishers.ofByteArray(payload)).build();
            // One deadline covers headers AND the bounded body; cancellation releases the HTTP exchange.
            var future=http.sendAsync(request,info->boundedBody());
            try {
                var response=future.get(timeout,java.util.concurrent.TimeUnit.MILLISECONDS);
                JsonNode node=json.readTree(response.body());
                if(node==null || !node.isObject())throw new Failure(Code.ASR_UNAVAILABLE);
                if(response.statusCode()!=200) {
                    Code code=Code.ASR_UNAVAILABLE;
                    if(response.statusCode()==413)code="AUDIO_TOO_LONG".equals(node.path("code").asText())?Code.AUDIO_TOO_LONG:Code.TOO_LARGE;
                    if(response.statusCode()==415)code=Code.UNSUPPORTED_MEDIA;
                    if(response.statusCode()==422) {
                        code=switch(node.path("code").asText()) {
                            case "EMPTY_AUDIO" -> Code.EMPTY_AUDIO;
                            case "NO_SPEECH" -> Code.NO_SPEECH;
                            default -> Code.INVALID_AUDIO;
                        };
                    }
                    throw new Failure(code);
                }
                String text=node.path("transcript").asText("").strip();
                double duration=node.path("durationSeconds").asDouble(Double.NaN);
                if(!MODEL.equals(node.path("modelId").asText()) || !REVISION.equals(node.path("revision").asText())
                        || !RECIPE.equals(node.path("recipe").asText()) || !"vi".equals(node.path("language").asText())
                        || !node.path("modelFingerprint").asText().matches("[a-f0-9]{64}")
                        || !node.path("transcript").isTextual() || !node.path("durationSeconds").isNumber()
                        || text.isBlank() || text.length()>16000 || !Double.isFinite(duration) || duration<=0)
                    throw new Failure(Code.ASR_UNAVAILABLE);
                if(duration>maxSeconds)throw new Failure(Code.AUDIO_TOO_LONG);
                return new Transcription(text,"vi",duration,MODEL,REVISION,node.path("modelFingerprint").asText(),RECIPE);
            } finally {future.cancel(true);}
        } catch(InterruptedException e) {Thread.currentThread().interrupt();throw new Failure(Code.ASR_UNAVAILABLE);}
        catch(IOException | java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException e) {
            throw new Failure(Code.ASR_UNAVAILABLE);
        }
    }

    private static HttpResponse.BodySubscriber<byte[]> boundedBody() {
        return new HttpResponse.BodySubscriber<>() {
            final java.util.concurrent.CompletableFuture<byte[]> result=new java.util.concurrent.CompletableFuture<>();
            final ByteArrayOutputStream buffer=new ByteArrayOutputStream();
            java.util.concurrent.Flow.Subscription subscription;
            public java.util.concurrent.CompletionStage<byte[]> getBody() {return result;}
            public void onSubscribe(java.util.concurrent.Flow.Subscription value) {subscription=value;value.request(Long.MAX_VALUE);}
            public void onNext(java.util.List<java.nio.ByteBuffer> chunks) {
                for(var chunk:chunks) {
                    if(buffer.size()+chunk.remaining()>65536) {subscription.cancel();result.completeExceptionally(new IOException("ASR response too large"));return;}
                    byte[] bytes=new byte[chunk.remaining()];chunk.get(bytes);buffer.writeBytes(bytes);
                }
            }
            public void onError(Throwable error) {result.completeExceptionally(error);}
            public void onComplete() {result.complete(buffer.toByteArray());}
        };
    }
}
