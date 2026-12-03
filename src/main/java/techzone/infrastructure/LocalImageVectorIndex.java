package techzone.infrastructure;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Exact image cosine index for the local baseline, independently checksummed and atomically replaced. */
@Component
public class LocalImageVectorIndex implements ImageVectorIndex {
    private final ImageEncoder encoder;
    private final ImageCatalogSnapshot snapshots;
    private final LicensedCatalogImageStore images;
    private final ObjectMapper json;
    private final Path file;
    private final double minCosine;
    private final Duration maxAge;
    public LocalImageVectorIndex(ImageEncoder encoder,ImageCatalogSnapshot snapshots,LicensedCatalogImageStore images,ObjectMapper json,
            @Value("${techzone.image.vector.path:out/catalog-index/image-vectors.json}") String file,
            @Value("${techzone.image.min-cosine:0.675}") double minCosine,
            @Value("${techzone.image.max-age-hours:24}") long maxAgeHours) {
        this.encoder=encoder;this.snapshots=snapshots;this.images=images;this.json=json;this.file=Path.of(file);this.minCosine=minCosine;this.maxAge=Duration.ofHours(maxAgeHours);
        if(!Double.isFinite(minCosine) || minCosine<-1 || minCosine>1 || maxAgeHours<1)throw new IllegalArgumentException("Invalid image index policy");
    }
    public Candidates nearest(Path image,int limit) {
        if(limit<1 || limit>1000)throw new IllegalArgumentException("Image candidate limit must be 1..1000");
        try {
            IndexFile index=load();Payload p=index.payload();requireCurrent(p,snapshots.capture());
            var encoded=encoder.encode(image);
            if(!p.model().equals(encoded.metadata()))throw new IllegalStateException("Image query/index model differs");
            LocalSiglipImageEncoder.validateVector(encoded.vector());
            requireCurrent(p,snapshots.capture());
            Map<Long,Match> groups=new HashMap<>();
            for(Row row:p.rows()) {
                double score=Math.max(-1,Math.min(1,dot(row.vector(),encoded.vector())));if(score<minCosine)continue;
                for(var entry:row.products().entrySet()) {
                    long product=Long.parseLong(entry.getKey());Match old=groups.get(product);
                    Set<Long> ids=new TreeSet<>(entry.getValue());if(old!=null)ids.addAll(old.variantIds());
                    boolean better=old==null || score>old.similarity() || score==old.similarity() && row.imageSha256().compareTo(old.imageSha256())<0;
                    groups.put(product,new Match(product,List.copyOf(ids),better?score:old.similarity(),better?row.imageUrl():old.imageUrl(),better?row.imageSha256():old.imageSha256(),better?row.imageCredit():old.imageCredit()));
                }
            }
            return new Candidates(index.contentSha256(),groups.values().stream().sorted(Comparator.comparingDouble(Match::similarity).reversed().thenComparingLong(Match::productId)).limit(limit).toList());
        } catch(ImageEncoder.Failure failure) {throw failure;}
        catch(java.io.IOException|RuntimeException e) {throw new ImageEncoder.Failure(ImageEncoder.Code.IMAGE_SEARCH_UNAVAILABLE);}
    }
    public Map<String,Object> rebuild(Path manifest) throws java.io.IOException {
        var current=snapshots.capture();var source=snapshots.fromManifest(manifest,current.scope());
        if(!current.fingerprint().equals(source.fingerprint()))throw new IllegalStateException("IMAGE manifest is stale; refresh before vector build");
        var model=encoder.metadata();LocalSiglipImageEncoder.validateMetadata(model);
        List<Row> rows=new ArrayList<>();
        for(var asset:assets(source.documents()).values()) {
            var encoded=encoder.encode(images.publishedPath(asset.imageUrl(),asset.imageSha256()));
            if(!model.equals(encoded.metadata()))throw new IllegalStateException("Image encoder changed during rebuild");
            LocalSiglipImageEncoder.validateVector(encoded.vector());
            rows.add(new Row(asset.imageSha256(),asset.imageUrl(),asset.products(),asset.imageCredit(),encoded.vector()));
        }
        if(!current.fingerprint().equals(snapshots.capture().fingerprint()))throw new IllegalStateException("Licensed catalog changed during rebuild");
        var payload=new Payload("TECHZONE_IMAGE_VECTOR_V1",model,Instant.now().toString(),source.scope(),source.fingerprint(),TechZoneFixtureFeedSource.sha256(Files.readAllBytes(manifest)),source.documents(),rows);
        var index=new IndexFile(payload,snapshots.hash(payload));byte[] bytes=snapshots.bytes(index);
        if(bytes.length>64_000_000)throw new IllegalStateException("Image vector file exceeds local limit");
        Path directory=file.toAbsolutePath().getParent();Files.createDirectories(directory);Path temp=Files.createTempFile(directory,"image-vectors-",".tmp");
        try {Files.write(temp,bytes);Files.move(temp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}finally {Files.deleteIfExists(temp);}
        return Map.of("images",rows.size(),"documents",source.documents().size(),"indexVersion",index.contentSha256(),"catalogSnapshot",source.fingerprint(),"model",model,"path",file.toString());
    }
    public Map<String,Object> verifyCurrent() throws java.io.IOException {
        var p=load().payload();requireCurrent(p,snapshots.capture());
        if(!p.model().equals(encoder.metadata()))throw new IllegalStateException("Image encoder/index differs");
        requireCurrent(p,snapshots.capture());
        return Map.of("scope",p.scope(),"documents",p.documents().size(),"images",p.rows().size());
    }
    private IndexFile load() throws java.io.IOException {
        if(Files.size(file)>64_000_000)throw new IllegalStateException("Image index too large");
        IndexFile index=json.readValue(Files.readAllBytes(file),IndexFile.class);Payload p=index.payload();
        if(p==null || !"TECHZONE_IMAGE_VECTOR_V1".equals(p.format()) || !snapshots.hash(p).equals(index.contentSha256()) || p.rows()==null || p.rows().size()>10000)throw new IllegalStateException("Invalid image index/checksum");
        LocalSiglipImageEncoder.validateMetadata(p.model());
        if(!snapshots.snapshot(p.scope(),p.documents()).fingerprint().equals(p.catalogSnapshot()))throw new IllegalStateException("Invalid image snapshot");
        var assets=assets(p.documents());Set<String> seen=new HashSet<>();
        for(Row row:p.rows()) {
            LocalSiglipImageEncoder.validateVector(row.vector());Row expected=assets.get(row.imageSha256());
            if(!seen.add(row.imageSha256()) || expected==null || !expected.products().equals(row.products()) || !expected.imageUrl().equals(row.imageUrl()) || !expected.imageCredit().equals(row.imageCredit()))throw new IllegalStateException("Invalid image association");
        }
        if(!seen.equals(assets.keySet()))throw new IllegalStateException("Missing image vectors");
        return index;
    }
    @SuppressWarnings("unchecked") private Map<String,Row> assets(List<Map<String,Object>> documents) {
        Map<String,Row> assets=new TreeMap<>();
        for(var doc:documents) {
            long variant=((Number)doc.get("variantId")).longValue();String product=doc.get("productId").toString();
            if(!Boolean.FALSE.equals(doc.get("configurationEvidence")))throw new IllegalStateException("Images cannot attest configuration");
            for(var image:(List<Map<String,Object>>)doc.get("images")) {
                String hash=image.get("contentSha256").toString(),url=image.get("imageUrl").toString();
                if(!hash.matches("[a-f0-9]{64}") || !url.matches("/catalog/licensed/"+hash+"\\.(png|jpg)"))throw new IllegalStateException("Invalid asset identity");
                var credit=Map.of("sourceUrl",image.get("sourceUrl").toString(),"license",image.get("license").toString(),"licenseUrl",image.get("licenseUrl").toString(),"attribution",image.get("attribution").toString());
                Row existing=assets.computeIfAbsent(hash,k->new Row(hash,url,new TreeMap<>(),credit,null));
                if(!url.equals(existing.imageUrl()))throw new IllegalStateException("Conflicting image identity");
                List<Long> ids=existing.products().computeIfAbsent(product,k->new ArrayList<>());if(!ids.contains(variant))ids.add(variant);ids.sort(Long::compare);
            }
        }
        if(assets.size()>10000)throw new IllegalStateException("Too many images for local index");return assets;
    }
    private void requireCurrent(Payload p,ImageCatalogSnapshot.Snapshot current) {
        Instant built=Instant.parse(p.createdAt());
        if(!p.scope().equals(current.scope()) || !p.catalogSnapshot().equals(current.fingerprint()) || built.isAfter(Instant.now()) || built.plus(maxAge).isBefore(Instant.now()))throw new IllegalStateException("Stale image index");
    }
    private static double dot(double[] a,double[] b) {double n=0;for(int i=0;i<a.length;i++)n+=a[i]*b[i];return n;}
    public record Row(String imageSha256,String imageUrl,Map<String,List<Long>> products,Map<String,String> imageCredit,double[] vector) { }
    public record Payload(String format,ImageEncoder.Metadata model,String createdAt,String scope,String catalogSnapshot,String manifestSha256,List<Map<String,Object>> documents,List<Row> rows) { }
    public record IndexFile(Payload payload,String contentSha256) { }
}
