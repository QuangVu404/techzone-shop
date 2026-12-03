package techzone.infrastructure;

import com.fasterxml.jackson.databind.*;
import java.net.URI;
import java.net.http.*;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.io.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class LocalSiglipImageEncoder implements ImageEncoder {
    public static final String MODEL="google/siglip-base-patch16-224";
    public static final String REVISION="7fd15f0689c79d79e38b1c2e2e2370a7bf2761ed";
    public static final String RECIPE="siglip-exif-white-rgb-bicubic224-l2-v1";
    public static final int DIMENSIONS=768;
    private final ObjectMapper json;
    private final URI endpoint;
    private final HttpClient http;
    private final long timeout;
    public LocalSiglipImageEncoder(ObjectMapper json,
            @Value("${techzone.image.encoder.endpoint:http://127.0.0.1:8093}") String endpoint,
            @Value("${techzone.image.encoder.timeout-ms:20000}") long timeout) {
        this.json=json;this.endpoint=URI.create(endpoint);this.timeout=timeout;
        if(!"http".equals(this.endpoint.getScheme()) || !Set.of("127.0.0.1","localhost","[::1]","image").contains(this.endpoint.getHost())
                || this.endpoint.getUserInfo()!=null || this.endpoint.getQuery()!=null || this.endpoint.getFragment()!=null
                || !Set.of("","/").contains(this.endpoint.getPath()) || timeout<1 || timeout>125000)
            throw new IllegalArgumentException("Image encoder requires loopback HTTP origin and bounded timeout");
        http=HttpClient.newBuilder().connectTimeout(Duration.ofMillis(Math.min(timeout,1000))).build();
    }
    public Metadata metadata() {return metadata(send(null));}
    public Encoded encode(Path image) {
        JsonNode node=send(image);Metadata metadata=metadata(node);
        JsonNode array=node.path("vector");
        if(!array.isArray() || array.size()!=DIMENSIONS)throw unavailable();
        double[] vector=new double[DIMENSIONS];
        for(int i=0;i<vector.length;i++) {if(!array.get(i).isNumber())throw unavailable();vector[i]=array.get(i).asDouble();}
        validateVector(vector);return new Encoded(metadata,vector);
    }
    private JsonNode send(Path image) {
        try {
            var request=HttpRequest.newBuilder(endpoint.resolve(image==null?"/metadata":"/encode")).timeout(Duration.ofMillis(timeout));
            if(image==null)request.GET();else {
                // A bounded memory body releases the staging file before early503/timeout.
                byte[] payload;
                try(var input=java.nio.file.Files.newInputStream(image)) {payload=input.readNBytes(8*1024*1024+1);}
                if(payload.length>8*1024*1024)throw new Failure(Code.TOO_LARGE);
                request.header("Content-Type","application/octet-stream").POST(HttpRequest.BodyPublishers.ofByteArray(payload));
            }
            var future=http.sendAsync(request.build(),info->boundedBody());
            try {
                var response=future.get(timeout,TimeUnit.MILLISECONDS);
                JsonNode node=json.readTree(response.body());
                if(node==null || !node.isObject())throw unavailable();
                if(response.statusCode()!=200) {
                    Code code=switch(response.statusCode()) {
                        case 413 -> "TOO_MANY_PIXELS".equals(node.path("code").asText())?Code.TOO_MANY_PIXELS:Code.TOO_LARGE;
                        case 415 -> Code.UNSUPPORTED_MEDIA;
                        case 422 -> "EMPTY_IMAGE".equals(node.path("code").asText())?Code.EMPTY_IMAGE:Code.INVALID_IMAGE;
                        default -> Code.IMAGE_SEARCH_UNAVAILABLE;
                    };
                    throw new Failure(code);
                }
                return node;
            } finally {future.cancel(true);}
        } catch(InterruptedException e) {Thread.currentThread().interrupt();throw unavailable();}
        catch(IOException|ExecutionException|TimeoutException e) {throw unavailable();}
    }
    private Metadata metadata(JsonNode node) {
        Metadata result=new Metadata(node.path("modelId").asText(),node.path("revision").asText(),node.path("modelFingerprint").asText(),node.path("recipe").asText(),node.path("dimensions").asInt());
        validateMetadata(result);return result;
    }
    public static void validateMetadata(Metadata m) {
        if(m==null || !MODEL.equals(m.modelId()) || !REVISION.equals(m.revision()) || !RECIPE.equals(m.recipe())
                || m.dimensions()!=DIMENSIONS || m.modelFingerprint()==null || !m.modelFingerprint().matches("[a-f0-9]{64}"))throw unavailable();
    }
    public static void validateVector(double[] v) {
        if(v==null || v.length!=DIMENSIONS)throw unavailable();
        double norm=0;for(double n:v) {if(!Double.isFinite(n))throw unavailable();norm+=n*n;}
        if(Math.abs(norm-1)>0.001)throw unavailable();
    }
    private static Failure unavailable() {return new Failure(Code.IMAGE_SEARCH_UNAVAILABLE);}
    private static HttpResponse.BodySubscriber<byte[]> boundedBody() {
        return new HttpResponse.BodySubscriber<>() {
            final CompletableFuture<byte[]> result=new CompletableFuture<>();
            final ByteArrayOutputStream buffer=new ByteArrayOutputStream();
            java.util.concurrent.Flow.Subscription subscription;
            public CompletionStage<byte[]> getBody() {return result;}
            public void onSubscribe(java.util.concurrent.Flow.Subscription s) {subscription=s;s.request(Long.MAX_VALUE);}
            public void onNext(List<java.nio.ByteBuffer> chunks) {
                for(var chunk:chunks) {
                    if(buffer.size()+chunk.remaining()>65536) {subscription.cancel();result.completeExceptionally(new IOException("Image encoder response exceeds limit"));return;}
                    byte[] bytes=new byte[chunk.remaining()];chunk.get(bytes);buffer.writeBytes(bytes);
                }
            }
            public void onError(Throwable e) {result.completeExceptionally(e);}
            public void onComplete() {result.complete(buffer.toByteArray());}
        };
    }
}
