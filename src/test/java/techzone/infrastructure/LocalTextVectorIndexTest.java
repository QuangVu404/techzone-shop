package techzone.infrastructure;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

class LocalTextVectorIndexTest {
    @TempDir Path directory;
    ObjectMapper json=new ObjectMapper();
    TextEmbeddingClient encoder=mock(TextEmbeddingClient.class);
    CatalogImportRepository repository=mock(CatalogImportRepository.class);
    CatalogApprovalPolicy policy=mock(CatalogApprovalPolicy.class);
    SemanticCatalogSnapshot snapshots=new SemanticCatalogSnapshot(repository,policy,json);
    TextEmbeddingClient.Metadata model=new TextEmbeddingClient.Metadata(TextEmbeddingClient.MODEL,TextEmbeddingClient.REVISION,"a".repeat(64),384,TextEmbeddingClient.RECIPE);
    CatalogImportRepository.IndexDocument document=new CatalogImportRepository.IndexDocument(1,"SYNTHETIC-SKU","Actual Model","Acer","Computer",null,null,null,9,
            List.of(Map.of("key","RAM","value","16","unit","GB","source","feed","verified",false),Map.of("key","CPU","value","Intel","source","review","verified",true)),List.of(Map.of("sourceKey","attribution-license")));
    double[] unit() {double[] v=new double[384];v[0]=1;return v;}
    @BeforeEach void setup() {
        when(policy.indexScope()).thenReturn("test:DEMO:true");
        when(repository.loadTextIndexDocuments()).thenReturn(List.of(document));
        when(encoder.metadata()).thenReturn(model);
        when(encoder.encode(anyList(),anyBoolean())).thenAnswer(a->new TextEmbeddingClient.Encoded(model,((List<?>)a.getArgument(0)).stream().map(x->unit()).toList()));
    }
    LocalTextVectorIndex index() {return new LocalTextVectorIndex(encoder,snapshots,json,directory.resolve("vectors.json"),0.80,Duration.ofHours(24));}
    Path manifest() throws Exception {
        Path manifest=directory.resolve("text-index.jsonl");
        Files.writeString(manifest,json.writeValueAsString(snapshots.capture().documents().getFirst())+"\n");return manifest;
    }
    @Test void buildsVersionedIndexAndRetrievesRealIdentities() throws Exception {
        var index=index();var built=index.rebuild(manifest());
        assertThat(built.get("documents")).isEqualTo(1);
        assertThat(index.nearest("máy tính",10)).containsExactly(1L);
        var stored=json.readTree(Files.readString(directory.resolve("vectors.json")));
        assertThat(stored.path("payload").path("model").path("revision").asText()).isEqualTo(TextEmbeddingClient.REVISION);
        assertThat(stored.findValuesAsText("sourceKey")).contains("attribution-license");
    }
    @Test void embeddingContainsFactsAndVerificationLabelsButNoOperationalMetadataOrPrices() {
        var d=new SemanticCatalogSnapshot.Document(1,2,"FAKE-999","Actual Model","Acer","Computer",List.of(
                Map.of("key","RAM","value","16","verified",false),Map.of("key","CPU","value","Intel","verified",true),
                Map.of("key","SOURCE_URL","value","secret-url"),Map.of("key","PRICE_VND","value","12345678"),Map.of("key","INTERNAL_BATCH_NUMBER","value","batch-123")),List.of(Map.of("sourceKey","PRIVATE-METADATA")));
        String text=SemanticCatalogSnapshot.embeddingText(d);
        assertThat(text).contains("Actual Model","Acer","Computer","Verified specifications: CPU: Intel","Unverified source specifications: RAM: 16")
                .doesNotContain("FAKE-999","PRIVATE-METADATA","secret-url","12345678","batch-123");
    }
    @Test void recommendationRanksOnlyEligibleRowsEvenBelowSearchThreshold() throws Exception {
        var other=new CatalogImportRepository.IndexDocument(2,"SECOND","Accessory","Brand","Peripheral",null,null,null,10,List.of(),List.of());
        when(repository.loadTextIndexDocuments()).thenReturn(List.of(document,other));
        var manifest=directory.resolve("both.jsonl");
        Files.writeString(manifest,String.join("\n",snapshots.capture().documents().stream().map(d->{try{return json.writeValueAsString(d);}catch(Exception e){throw new RuntimeException(e);}}).toList())+"\n");
        var index=index();index.rebuild(manifest);
        double[] orthogonal=new double[384];orthogonal[1]=1;
        when(encoder.encode(anyList(),eq(true))).thenReturn(new TextEmbeddingClient.Encoded(model,List.of(orthogonal)));
        assertThat(index.nearest("query",10)).isEmpty();
        assertThat(index.nearestWithin("query",List.of(2L),10)).containsExactly(2L);
        assertThat(index.nearestWithin("query",List.of(2L,1L),10)).containsExactly(1L,2L);
        assertThatThrownBy(()->index.nearestWithin("query",List.of(999L),10)).hasMessageContaining("missing");
        assertThatThrownBy(()->index.nearestWithin("query",List.of(1L,1L),10)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void recommendationRechecksSnapshotAfterEncodingAndRejectsModelDrift() throws Exception {
        var index=index();index.rebuild(manifest());
        var changed=new TextEmbeddingClient.Metadata(model.modelId(),model.revision(),"b".repeat(64),384,model.recipe());
        when(encoder.encode(anyList(),eq(true))).thenReturn(new TextEmbeddingClient.Encoded(changed,List.of(unit())));
        assertThatThrownBy(()->index.nearestWithin("query",List.of(1L),10)).hasMessageContaining("model differ");
        when(encoder.encode(anyList(),eq(true))).thenAnswer(a->{when(repository.loadTextIndexDocuments()).thenReturn(List.of());return new TextEmbeddingClient.Encoded(model,List.of(unit()));});
        assertThatThrownBy(()->index.nearestWithin("query",List.of(1L),10)).hasMessageContaining("stale");
    }
    @Test void staleCatalogScopeAndCorruptionAreRejected() throws Exception {
        var index=index();index.rebuild(manifest());
        when(repository.loadTextIndexDocuments()).thenReturn(List.of());
        assertThatThrownBy(()->index.nearest("query",10)).hasMessageContaining("stale");
        when(repository.loadTextIndexDocuments()).thenReturn(List.of(document));
        when(policy.indexScope()).thenReturn("production:false");
        assertThatThrownBy(()->index.nearest("query",10)).hasMessageContaining("stale");
        when(policy.indexScope()).thenReturn("test:DEMO:true");
        Files.writeString(directory.resolve("vectors.json"),"corrupt");
        assertThatThrownBy(()->index.nearest("query",10)).isInstanceOf(IllegalStateException.class);
    }
    @Test void missingIndexModelMismatchAndTimeoutFailClosed() throws Exception {
        var index=index();assertThatThrownBy(()->index.nearest("query",10)).isInstanceOf(IllegalStateException.class);
        index.rebuild(manifest());
        var other=new TextEmbeddingClient.Metadata(model.modelId(),model.revision(),"b".repeat(64),384,model.recipe());
        when(encoder.encode(anyList(),eq(true))).thenReturn(new TextEmbeddingClient.Encoded(other,List.of(unit())));
        assertThatThrownBy(()->index.nearest("query",10)).hasMessageContaining("model differ");
        when(encoder.encode(anyList(),eq(true))).thenThrow(new IllegalStateException("timeout"));
        assertThatThrownBy(()->index.nearest("query",10)).hasMessageContaining("timeout");
    }
    @Test void oldManifestAndCatalogChangeDuringEncodeNeverReplaceWorkingIndex() throws Exception {
        var index=index();Path manifest=manifest();index.rebuild(manifest);
        byte[] working=Files.readAllBytes(directory.resolve("vectors.json"));
        when(repository.loadTextIndexDocuments()).thenReturn(List.of());
        assertThatThrownBy(()->index.rebuild(manifest)).hasMessageContaining("stale");
        when(repository.loadTextIndexDocuments()).thenReturn(List.of(document));
        when(encoder.encode(anyList(),eq(false))).thenAnswer(a->{when(repository.loadTextIndexDocuments()).thenReturn(List.of());return new TextEmbeddingClient.Encoded(model,List.of(unit()));});
        assertThatThrownBy(()->index.rebuild(manifest)).hasMessageContaining("Catalog changed");
        assertThat(Files.readAllBytes(directory.resolve("vectors.json"))).isEqualTo(working);
    }
    @Test void invalidNumericVectorsAndDimensionsAreRejected() {
        assertThatThrownBy(()->TextEmbeddingClient.validateVector(new double[384])).isInstanceOf(IllegalStateException.class);
        var bad=unit();bad[0]=Double.NaN;assertThatThrownBy(()->TextEmbeddingClient.validateVector(bad)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(()->TextEmbeddingClient.validateVector(new double[12])).isInstanceOf(IllegalStateException.class);
    }
    @Test void expiryAndCatalogChangeDuringQueryAreRejectedAfterWarmLoad() throws Exception {
        var index=index();index.rebuild(manifest());
        assertThat(index.nearest("query",10)).containsExactly(1L);
        when(encoder.encode(anyList(),eq(true))).thenAnswer(a->{when(repository.loadTextIndexDocuments()).thenReturn(List.of());return new TextEmbeddingClient.Encoded(model,List.of(unit()));});
        assertThatThrownBy(()->index.nearest("query",10)).hasMessageContaining("stale");
        when(repository.loadTextIndexDocuments()).thenReturn(List.of(document));
        var original=json.readValue(Files.readAllBytes(directory.resolve("vectors.json")),LocalTextVectorIndex.IndexFile.class).payload();
        var expired=new LocalTextVectorIndex.Payload(original.format(),original.textRecipe(),original.model(),Instant.now().minus(Duration.ofDays(2)).toString(),original.scope(),original.catalogSnapshot(),original.manifestSha256(),original.rows());
        Files.write(directory.resolve("vectors.json"),snapshots.bytes(new LocalTextVectorIndex.IndexFile(expired,snapshots.hash(expired))));
        assertThatThrownBy(()->index.nearest("query",10)).hasMessageContaining("stale");
    }
}
