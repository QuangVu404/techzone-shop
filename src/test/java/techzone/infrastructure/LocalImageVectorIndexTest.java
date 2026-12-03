package techzone.infrastructure;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.fasterxml.jackson.databind.*;
import java.nio.file.*;
import java.util.*;
import java.time.Instant;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

class LocalImageVectorIndexTest {
    @TempDir Path directory;
    ImageEncoder encoder;
    ImageCatalogSnapshot snapshots;
    LicensedCatalogImageStore images;
    ObjectMapper json=new ObjectMapper().enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);
    ImageEncoder.Metadata model=new ImageEncoder.Metadata(LocalSiglipImageEncoder.MODEL,LocalSiglipImageEncoder.REVISION,"a".repeat(64),LocalSiglipImageEncoder.RECIPE,768);
    Path file,manifest,photo;
    List<Map<String,Object>> documents;
    @BeforeEach void prepare() throws Exception {
        encoder=mock(ImageEncoder.class);images=mock(LicensedCatalogImageStore.class);
        snapshots=mock(ImageCatalogSnapshot.class);file=directory.resolve("vectors.json");manifest=directory.resolve("image-index.jsonl");photo=directory.resolve("photo.png");Files.write(photo,new byte[]{1});
        documents=List.of(document(1,10,"a"),document(2,10,"a"),document(3,11,"b"));
        when(snapshots.bytes(any())).thenAnswer(a->json.writeValueAsBytes(a.getArgument(0)));
        when(snapshots.hash(any())).thenAnswer(a->TechZoneFixtureFeedSource.sha256(json.writeValueAsBytes(a.getArgument(0))));
        when(snapshots.snapshot(anyString(),anyList())).thenAnswer(a->new ImageCatalogSnapshot.Snapshot(a.getArgument(0),"snapshot",a.getArgument(1)));
        when(snapshots.capture()).thenReturn(new ImageCatalogSnapshot.Snapshot("db:DEMO","snapshot",documents));
        when(snapshots.fromManifest(any(),any())).thenReturn(new ImageCatalogSnapshot.Snapshot("db:DEMO","snapshot",documents));
        when(images.publishedPath(any(),any())).thenReturn(photo);when(encoder.metadata()).thenReturn(model);
        when(encoder.encode(any())).thenReturn(new ImageEncoder.Encoded(model,vector(0)));
        Files.writeString(manifest,"licensed manifest");
    }
    Map<String,Object> document(long variant,long product,String hash) {
        return Map.of("variantId",variant,"productId",product,"configurationEvidence",false,"images",List.of(Map.of("contentSha256",hash.repeat(64),"imageUrl","/catalog/licensed/"+hash.repeat(64)+".png","sourceUrl","https://example.test/source","license","CC0-1.0","licenseUrl","https://creativecommons.org/publicdomain/zero/1.0/","attribution","Original fixture")));
    }
    double[] vector(int position) {double[] v=new double[768];v[position]=1;return v;}
    LocalImageVectorIndex index() {return new LocalImageVectorIndex(encoder,snapshots,images,json,file.toString(),.8,24);}
    @Test void oneVectorPerAssetAndProductGroupingPreservesAllVariantIdsAndStableTies() throws Exception {
        var index=index();assertThat(index.rebuild(manifest).get("images")).isEqualTo(2);
        var matches=index.nearest(photo,100).products();assertThat(matches).extracting(ImageVectorIndex.Match::productId).containsExactly(10L,11L);
        assertThat(matches.getFirst().variantIds()).containsExactly(1L,2L);assertThat(matches.getFirst().imageCredit()).containsEntry("attribution","Original fixture");
    }
    @Test void validIndexWithNoSimilarImageReturnsEmptyInsteadOfUnavailable() throws Exception {
        var index=index();index.rebuild(manifest);when(encoder.encode(photo)).thenReturn(new ImageEncoder.Encoded(model,vector(1)));
        assertThat(index.nearest(photo,100).products()).isEmpty();
    }
    @Test void missingCorruptAndChecksumTamperingAreUnavailable() throws Exception {
        var index=index();assertThatThrownBy(()->index.nearest(photo,100)).isInstanceOf(ImageEncoder.Failure.class);
        for(String bad:List.of("not JSON","null","{}","{\"payload\":{}}")) {
            Files.writeString(file,bad);assertThatThrownBy(()->index.nearest(photo,100)).isInstanceOf(ImageEncoder.Failure.class);
        }
        index.rebuild(manifest);var node=(com.fasterxml.jackson.databind.node.ObjectNode)json.readTree(file.toFile());node.put("contentSha256","b".repeat(64));json.writeValue(file.toFile(),node);
        assertThatThrownBy(()->index.nearest(photo,100)).isInstanceOf(ImageEncoder.Failure.class);
    }
    @Test void staleScopeOrCatalogDoesNotLeakOldCandidates() throws Exception {
        var index=index();index.rebuild(manifest);
        for(var snapshot:List.of(new ImageCatalogSnapshot.Snapshot("another:PRODUCTION","snapshot",documents),new ImageCatalogSnapshot.Snapshot("db:DEMO","changed",documents))) {
            when(snapshots.capture()).thenReturn(snapshot);assertThatThrownBy(()->index.nearest(photo,100)).isInstanceOf(ImageEncoder.Failure.class);
        }
        when(snapshots.capture()).thenReturn(new ImageCatalogSnapshot.Snapshot("db:DEMO","snapshot",documents));
        var old=json.readValue(file.toFile(),LocalImageVectorIndex.IndexFile.class).payload();
        var expired=new LocalImageVectorIndex.Payload(old.format(),old.model(),Instant.now().minusSeconds(90000).toString(),old.scope(),old.catalogSnapshot(),old.manifestSha256(),old.documents(),old.rows());
        json.writeValue(file.toFile(),new LocalImageVectorIndex.IndexFile(expired,TechZoneFixtureFeedSource.sha256(json.writeValueAsBytes(expired))));
        clearInvocations(encoder);assertThatThrownBy(()->index.nearest(photo,100)).isInstanceOf(ImageEncoder.Failure.class);verifyNoInteractions(encoder);
    }
    @Test void rechecksSnapshotAfterEncodingAndRejectsChangedModel() throws Exception {
        var index=index();index.rebuild(manifest);
        when(encoder.encode(photo)).thenAnswer(a->{when(snapshots.capture()).thenReturn(new ImageCatalogSnapshot.Snapshot("db:DEMO","changed",documents));return new ImageEncoder.Encoded(model,vector(0));});
        assertThatThrownBy(()->index.nearest(photo,100)).isInstanceOf(ImageEncoder.Failure.class);
        when(snapshots.capture()).thenReturn(new ImageCatalogSnapshot.Snapshot("db:DEMO","snapshot",documents));
        doReturn(new ImageEncoder.Encoded(new ImageEncoder.Metadata(model.modelId(),model.revision(),"b".repeat(64),model.recipe(),768),vector(0))).when(encoder).encode(photo);
        assertThatThrownBy(()->index.nearest(photo,100)).isInstanceOf(ImageEncoder.Failure.class);
    }
    @Test void failedRebuildRetainsExactPreviousPublishedBytesAndCleansTemporaryFiles() throws Exception {
        var index=index();index.rebuild(manifest);byte[] previous=Files.readAllBytes(file);
        doThrow(new ImageEncoder.Failure(ImageEncoder.Code.IMAGE_SEARCH_UNAVAILABLE)).when(encoder).encode(any());
        assertThatThrownBy(()->index.rebuild(manifest)).isInstanceOf(ImageEncoder.Failure.class);
        assertThat(Files.readAllBytes(file)).isEqualTo(previous);try(var paths=Files.list(directory)) {assertThat(paths.filter(p->p.toString().endsWith(".tmp"))).isEmpty();}
    }
    @Test void staleManifestAndCatalogChangeDuringBuildNeverPublish() throws Exception {
        var index=index();when(snapshots.fromManifest(any(),any())).thenReturn(new ImageCatalogSnapshot.Snapshot("db:DEMO","old",documents));
        assertThatThrownBy(()->index.rebuild(manifest)).isInstanceOf(IllegalStateException.class);assertThat(Files.exists(file)).isFalse();
        when(snapshots.fromManifest(any(),any())).thenReturn(new ImageCatalogSnapshot.Snapshot("db:DEMO","snapshot",documents));
        when(encoder.encode(any())).thenAnswer(a->{when(snapshots.capture()).thenReturn(new ImageCatalogSnapshot.Snapshot("db:DEMO","changed",documents));return new ImageEncoder.Encoded(model,vector(0));});
        assertThatThrownBy(()->index.rebuild(manifest)).isInstanceOf(IllegalStateException.class);assertThat(Files.exists(file)).isFalse();
    }
}
