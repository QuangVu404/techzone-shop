package techzone.infrastructure;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.core.type.TypeReference;
import java.nio.file.*;
import java.util.*;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.*;

/** Canonical licensed IMAGE manifest and environment scope; no pixels inferred from legacy URLs. */
@Component
public class ImageCatalogSnapshot {
    private final CatalogImportRepository repository;
    private final FileCatalogIndexAdapter manifests;
    private final LicensedCatalogImageStore images;
    private final CatalogApprovalPolicy policy;
    private final ObjectMapper json;
    public ImageCatalogSnapshot(CatalogImportRepository repository,FileCatalogIndexAdapter manifests,LicensedCatalogImageStore images,CatalogApprovalPolicy policy,ObjectMapper json) {
        this.repository=repository;this.manifests=manifests;this.images=images;this.policy=policy;this.json=json.copy().enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Snapshot capture() {
        var rows=repository.loadImageIndexDocuments();
        // A previously licensed association losing its bytes is an operational failure, not a no-match.
        for(var row:rows)for(var asset:row.images())images.publishedPath(asset.get("imageUrl").toString(),asset.get("contentSha256").toString());
        return snapshot(policy.indexScope(),rows.stream().map(manifests::imageDocument).toList());
    }
    public Snapshot fromManifest(Path path,String scope) throws java.io.IOException {
        if(Files.size(path)>32_000_000)throw new IllegalStateException("IMAGE manifest exceeds local limit");
        List<Map<String,Object>> rows=new ArrayList<>();
        try(var lines=Files.lines(path)) {for(String line:lines.toList())rows.add(json.readValue(line,new TypeReference<>(){}));}
        return snapshot(scope,rows);
    }
    public Snapshot snapshot(String scope,List<Map<String,Object>> documents) {
        var sorted=documents.stream().sorted(Comparator.comparingLong(n->((Number)n.get("variantId")).longValue())).toList();
        if(sorted.size()>10000 || sorted.stream().map(r->r.get("variantId")).distinct().count()!=sorted.size())throw new IllegalStateException("Invalid IMAGE document count/identity");
        return new Snapshot(scope,hash(Map.of("scope",scope,"documents",sorted)),sorted);
    }
    public String hash(Object value) {return TechZoneFixtureFeedSource.sha256(bytes(value));}
    public byte[] bytes(Object value) {try{return json.writeValueAsBytes(value);}catch(java.io.IOException e){throw new IllegalStateException("Invalid image snapshot",e);}}
    public record Snapshot(String scope,String fingerprint,List<Map<String,Object>> documents) { }
}
