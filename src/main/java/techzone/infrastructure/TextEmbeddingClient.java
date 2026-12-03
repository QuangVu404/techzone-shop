package techzone.infrastructure;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** UC01 text encoder port adapter. Requests are bounded and only sent to loopback. */
@Component
public class TextEmbeddingClient {
    public static final String MODEL="intfloat/multilingual-e5-small";
    public static final String REVISION="fd1525a9fd15316a2d503bf26ab031a61d056e98";
    public static final String RECIPE="e5-mean-l2-512-v1";
    public static final int DIMENSIONS=384;
    private final ObjectMapper json;
    private final URI endpoint;
    private final HttpClient http;
    private final long queryTimeout,buildTimeout;

    public TextEmbeddingClient(ObjectMapper json,
            @Value("${techzone.search.embedding.endpoint:http://127.0.0.1:8091}") String endpoint,
            @Value("${techzone.search.embedding.timeout-ms:1500}") long queryTimeout,
            @Value("${techzone.search.embedding.build-timeout-ms:60000}") long buildTimeout) {
        this.json=json;this.endpoint=URI.create(endpoint);this.queryTimeout=queryTimeout;this.buildTimeout=buildTimeout;
        if(!"http".equals(this.endpoint.getScheme()) || !Set.of("127.0.0.1","localhost","[::1]","text").contains(this.endpoint.getHost())
                || this.endpoint.getUserInfo()!=null || this.endpoint.getQuery()!=null || this.endpoint.getFragment()!=null
                || !Set.of("","/").contains(this.endpoint.getPath()) || queryTimeout<1 || buildTimeout<1)
            throw new IllegalArgumentException("Text encoder must use a loopback HTTP origin and positive timeouts");
        http=HttpClient.newBuilder().connectTimeout(Duration.ofMillis(Math.min(queryTimeout,500))).build();
    }
    public Metadata metadata() {return readMetadata(send("/metadata",null,buildTimeout));}
    public Encoded encode(List<String> texts, boolean query) {
        if(texts.isEmpty() || texts.size()>32) throw new IllegalArgumentException("Encode 1..32 texts");
        JsonNode response=send("/encode",Map.of("texts",texts,"kind",query?"query":"passage"),query?queryTimeout:buildTimeout);
        Metadata metadata=readMetadata(response);
        if(!response.path("vectors").isArray() || response.path("vectors").size()!=texts.size()) throw new IllegalStateException("Encoder result count mismatch");
        List<double[]> vectors=new ArrayList<>();
        for(JsonNode row:response.path("vectors")) {
            double[] vector=new double[row.size()];
            for(int n=0;n<row.size();n++) {
                if(!row.get(n).isNumber())throw new IllegalStateException("Non-numeric embedding");
                vector[n]=row.get(n).asDouble();
            }
            validateVector(vector);vectors.add(vector);
        }
        return new Encoded(metadata,List.copyOf(vectors));
    }
    private JsonNode send(String route,Object body,long timeout) {
        try {
            var request=HttpRequest.newBuilder(endpoint.resolve(route)).timeout(Duration.ofMillis(timeout));
            if(body==null)request.GET();else request.header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
            var response=http.send(request.build(),HttpResponse.BodyHandlers.ofString());
            if(response.statusCode()!=200 || response.body().length()>16_000_000)throw new IllegalStateException("Text encoder unavailable or oversized response");
            return json.readTree(response.body());
        } catch(InterruptedException e) {Thread.currentThread().interrupt();throw new IllegalStateException("Text encoder interrupted",e);}
        catch(java.io.IOException e) {throw new IllegalStateException("Text encoder unavailable",e);}
    }
    private Metadata readMetadata(JsonNode node) {
        Metadata result=new Metadata(node.path("modelId").asText(),node.path("revision").asText(),node.path("modelFingerprint").asText(),node.path("dimensions").asInt(),node.path("recipe").asText());
        validateMetadata(result);return result;
    }
    public static void validateMetadata(Metadata m) {
        if(m==null || !MODEL.equals(m.modelId()) || !REVISION.equals(m.revision()) || !RECIPE.equals(m.recipe())
                || m.dimensions()!=DIMENSIONS || m.modelFingerprint()==null || !m.modelFingerprint().matches("[a-f0-9]{64}"))
            throw new IllegalStateException("Incompatible embedding model or recipe");
    }
    public static void validateVector(double[] vector) {
        if(vector==null || vector.length!=DIMENSIONS) throw new IllegalStateException("Embedding dimension mismatch");
        double norm=0;
        for(double value:vector) {if(!Double.isFinite(value)) throw new IllegalStateException("Non-finite embedding");norm+=value*value;}
        if(Math.abs(norm-1)>0.001)throw new IllegalStateException("Embedding is not L2 normalized");
    }
    public record Metadata(String modelId,String revision,String modelFingerprint,int dimensions,String recipe) { }
    public record Encoded(Metadata metadata,List<double[]> vectors) { }
}
