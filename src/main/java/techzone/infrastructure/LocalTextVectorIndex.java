package techzone.infrastructure;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.*;
import java.time.*;
import java.util.*;

/** Immutable, checksummed exact-cosine index. Deliberately separate from IMAGE and UC12 ranking. */
public class LocalTextVectorIndex implements VectorIndex {
    private final TextEmbeddingClient encoder;
    private final SemanticCatalogSnapshot snapshots;
    private final ObjectMapper json;
    private final Path file;
    private final double minCosine;
    private final Duration maxAge;
    private volatile Loaded loaded;
    public LocalTextVectorIndex(TextEmbeddingClient encoder,SemanticCatalogSnapshot snapshots,ObjectMapper json,
            Path file,double minCosine,Duration maxAge) {
        if(!Double.isFinite(minCosine) || minCosine < -1 || minCosine>1 || maxAge.isNegative() || maxAge.isZero())throw new IllegalArgumentException("Invalid index policy");
        this.encoder=encoder;this.snapshots=snapshots;this.json=json;this.file=file;this.minCosine=minCosine;this.maxAge=maxAge;
    }
    @Override public List<Long> nearest(String query,int limit) {
        return ranked(query,limit,null);
    }
    @Override public List<Long> nearestWithin(String query,List<Long> eligibleIds,int limit) {
        if(eligibleIds==null || eligibleIds.size()>1000 || eligibleIds.stream().anyMatch(id->id==null || id<=0)
                || new HashSet<>(eligibleIds).size()!=eligibleIds.size())throw new IllegalArgumentException("Invalid eligible identities");
        if(eligibleIds.isEmpty())return List.of();
        return ranked(query,limit,Set.copyOf(eligibleIds));
    }
    private List<Long> ranked(String query,int limit,Set<Long> eligibleIds) {
        if(query==null || query.isBlank() || limit<1 || limit>1000)throw new IllegalArgumentException("Invalid text retrieval request");
        try {
            Payload index=load();
            requireCurrent(index,snapshots.capture());
            var rows=index.rows().stream().filter(row->eligibleIds==null || eligibleIds.contains(row.document().variantId())).toList();
            if(eligibleIds!=null && !rows.stream().map(row->row.document().variantId()).collect(java.util.stream.Collectors.toSet()).containsAll(eligibleIds))
                throw new IllegalStateException("Eligible candidates are missing from the current index");
            var encoded=encoder.encode(List.of(query),true);
            if(!index.model().equals(encoded.metadata()))throw new IllegalStateException("Index and query model differ");
            requireCurrent(index,snapshots.capture());
            double[] queryVector=encoded.vectors().getFirst();
            List<Score> scored=rows.stream().map(row->new Score(row.document().variantId(),dot(row.vector(),queryVector)))
                    .sorted(Comparator.comparingDouble(Score::cosine).reversed().thenComparingLong(Score::id)).toList();
            if(eligibleIds!=null)return scored.stream().limit(limit).map(Score::id).toList();
            List<Long> primary=scored.stream().filter(s->s.cosine()>=minCosine).limit(limit).map(Score::id).toList();
            if(!primary.isEmpty())return primary;
            // Adaptive second-tier floor for natural phrasing while still rejecting unrelated queries (< 0.81).
            double relaxedFloor=Math.min(minCosine,0.81);
            return scored.stream().filter(s->s.cosine()>=relaxedFloor).limit(Math.min(limit,12)).map(Score::id).toList();
        } catch(java.io.IOException e) {throw new IllegalStateException("Text index unavailable",e);}
    }
    public Map<String,Object> rebuild(Path manifest) throws java.io.IOException {
        var current=snapshots.capture();
        var source=snapshots.fromManifest(manifest,current.scope());
        if(!current.fingerprint().equals(source.fingerprint()))throw new IllegalStateException("TEXT manifest is stale: refresh after A01/A07 before building vectors");
        if(source.documents().size()>10000)throw new IllegalStateException("Catalog exceeds the supported local index size");
        var model=encoder.metadata();List<Row> rows=new ArrayList<>();
        for(int start=0;start<source.documents().size();start+=16) {
            var batch=source.documents().subList(start,Math.min(start+16,source.documents().size()));
            var texts=batch.stream().map(SemanticCatalogSnapshot::embeddingText).toList();
            var encoded=encoder.encode(texts,false);
            if(!model.equals(encoded.metadata()))throw new IllegalStateException("Encoder changed during rebuild");
            for(int i=0;i<batch.size();i++)rows.add(new Row(batch.get(i),texts.get(i),encoded.vectors().get(i)));
        }
        if(!current.fingerprint().equals(snapshots.capture().fingerprint()))throw new IllegalStateException("Catalog changed during vector rebuild; retry");
        var payload=new Payload("TECHZONE_TEXT_VECTOR_V1",SemanticCatalogSnapshot.TEXT_RECIPE,model,Instant.now().toString(),source.scope(),
                source.fingerprint(),TechZoneFixtureFeedSource.sha256(Files.readAllBytes(manifest)),List.copyOf(rows));
        var index=new IndexFile(payload,snapshots.hash(payload));
        byte[] encodedIndex=snapshots.bytes(index);
        if(encodedIndex.length>64_000_000)throw new IllegalStateException("Text index exceeds local file size limit");
        Path parent=file.toAbsolutePath().getParent();Files.createDirectories(parent);
        Path temp=Files.createTempFile(parent,"text-vectors-",".tmp");
        try {Files.write(temp,encodedIndex);Files.move(temp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}
        finally {Files.deleteIfExists(temp);}
        loaded=null;
        return Map.of("documents",rows.size(),"indexVersion",index.contentSha256(),"catalogSnapshot",source.fingerprint(),"manifestSha256",payload.manifestSha256(),"model",model,"path",file.toString());
    }
    public Map<String,Object> verifyCurrent() throws java.io.IOException {
        Payload p=load();requireCurrent(p,snapshots.capture());
        if(!p.model().equals(encoder.metadata()))throw new IllegalStateException("Text encoder/index differs");
        requireCurrent(p,snapshots.capture());
        return Map.of("scope",p.scope(),"documents",p.rows().size(),"catalogSnapshot",p.catalogSnapshot());
    }
    private Payload load() throws java.io.IOException {
        if(Files.size(file)>64_000_000)throw new IllegalStateException("Text index exceeds local limit");
        byte[] bytes=Files.readAllBytes(file);String hash=TechZoneFixtureFeedSource.sha256(bytes);
        Loaded cached=loaded;
        if(cached!=null && cached.fileHash().equals(hash))return cached.payload();
        IndexFile index=json.readValue(bytes,IndexFile.class);Payload p=index.payload();
        if(p==null || !"TECHZONE_TEXT_VECTOR_V1".equals(p.format()) || !SemanticCatalogSnapshot.TEXT_RECIPE.equals(p.textRecipe())
                || !snapshots.hash(p).equals(index.contentSha256()))throw new IllegalStateException("Text index is corrupt or incompatible");
        TextEmbeddingClient.validateMetadata(p.model());
        if(p.rows()==null || p.rows().size()>10000)throw new IllegalStateException("Invalid document count");
        for(Row row:p.rows()) {
            TextEmbeddingClient.validateVector(row.vector());
            if(!SemanticCatalogSnapshot.embeddingText(row.document()).equals(row.text()))throw new IllegalStateException("Text recipe mismatch");
        }
        if(!snapshots.snapshot(p.scope(),p.rows().stream().map(Row::document).toList()).fingerprint().equals(p.catalogSnapshot()))
            throw new IllegalStateException("Index snapshot does not match its documents");
        loaded=new Loaded(hash,p);return p;
    }
    private void requireCurrent(Payload p,SemanticCatalogSnapshot.Snapshot current) {
        Instant built=Instant.parse(p.createdAt());
        if(!current.scope().equals(p.scope()) || !current.fingerprint().equals(p.catalogSnapshot()) || built.isAfter(Instant.now()) || built.plus(maxAge).isBefore(Instant.now()))
            throw new IllegalStateException("Text index is stale for this database, environment or catalog snapshot");
    }
    private static double dot(double[] a,double[] b) {double result=0;for(int i=0;i<a.length;i++)result+=a[i]*b[i];return result;}
    public record Row(SemanticCatalogSnapshot.Document document,String text,double[] vector) { }
    public record Payload(String format,String textRecipe,TextEmbeddingClient.Metadata model,String createdAt,String scope,String catalogSnapshot,String manifestSha256,List<Row> rows) { }
    public record IndexFile(Payload payload,String contentSha256) { }
    private record Loaded(String fileHash,Payload payload) { }
    private record Score(long id,double cosine) { }
}
