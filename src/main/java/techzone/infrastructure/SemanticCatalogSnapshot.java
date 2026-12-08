package techzone.infrastructure;

import com.fasterxml.jackson.databind.*;
import java.nio.file.*;
import java.util.*;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.*;
import techzone.domain.catalog.TechnicalSpec;

/** Same post-remediation facts and provenance as TEXT. Commerce is enforced by the source query. */
@Component
public class SemanticCatalogSnapshot {
    public static final String TEXT_RECIPE="techzone-technical-text-v1";
    private static final Set<String> EMBEDDING_FACT_KEYS=Set.of("CPU","GPU","GPU_TYPE","OS","RAM","STORAGE","DISPLAY_RESOLUTION",
            "DISPLAY_SIZE","DISPLAY_TYPE","ASPECT_RATIO","PANEL_TYPE","PORTS","REFRESH_RATE","RESPONSE_TIME","WEIGHT",
            "BATTERY","BLUETOOTH","REGION","SOC","CELLULAR","USB","SIM","CONNECTOR","SOCKET","TDP","WATTAGE","WIFI",
            "INTERFACE","DIMENSIONS","MATERIALS","CAPACITY","FREQUENCY","CLOCK_SPEED","MEMORY_TYPE","STORAGE_TYPE","USB_VERSION");
    private final CatalogImportRepository repository;
    private final CatalogApprovalPolicy policy;
    private final ObjectMapper json;
    public SemanticCatalogSnapshot(CatalogImportRepository repository,CatalogApprovalPolicy policy,ObjectMapper json) {
        this.repository=repository;this.policy=policy;this.json=json.copy().enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Snapshot capture() {
        return snapshot(policy.indexScope(),repository.loadTextIndexDocuments().stream().map(d->new Document(
                d.variantId(),d.productId(),d.sku(),d.productName(),d.brand(),d.category(),d.technicalSpecifications(),d.dataSources())).toList());
    }
    public Snapshot fromManifest(Path manifest,String scope) throws java.io.IOException {
        List<Document> rows=new ArrayList<>();
        try(var lines=Files.lines(manifest)) {
            for(String line:lines.toList()) {
                JsonNode n=json.readTree(line);
                rows.add(new Document(n.path("variantId").asLong(),n.path("productId").asLong(),n.path("sku").asText(),
                        n.path("productName").asText(),n.path("brand").isNull()?null:n.path("brand").asText(),n.path("category").asText(),
                        maps(n.path("technicalSpecifications")),maps(n.path("dataSources"))));
            }
        }
        return snapshot(scope,rows);
    }
    private List<Map<String,Object>> maps(JsonNode node) {
        return json.convertValue(node,new com.fasterxml.jackson.core.type.TypeReference<List<Map<String,Object>>>() {});
    }
    public Snapshot snapshot(String scope,List<Document> documents) {
        var rows=documents.stream().sorted(Comparator.comparingLong(Document::variantId)).toList();
        Set<Long> ids=new HashSet<>();
        for(var row:rows)if(row.variantId()<=0 || !ids.add(row.variantId()))throw new IllegalStateException("Invalid or duplicate text document identity");
        return new Snapshot(scope,hash(Map.of("scope",scope,"recipe",TEXT_RECIPE,"documents",rows)),rows);
    }
    public String hash(Object value) {
        try {return TechZoneFixtureFeedSource.sha256(json.writeValueAsBytes(value));}
        catch(java.io.IOException e) {throw new IllegalStateException("Cannot fingerprint catalog",e);}
    }
    public byte[] bytes(Object value) throws java.io.IOException {return json.writeValueAsBytes(value);}
    public static String embeddingText(Document d) {
        StringBuilder verified=new StringBuilder(),unverified=new StringBuilder();
        for(var s:d.technicalSpecifications()) {
            String key=Objects.toString(s.get("key"),"").trim(),value=Objects.toString(s.get("value"),"").strip();
            if(!TechnicalSpec.isTechnicalFactKey(key) || !EMBEDDING_FACT_KEYS.contains(key.toUpperCase(Locale.ROOT)) || value.isBlank())continue;
            (Boolean.TRUE.equals(s.get("verified"))?verified:unverified).append(key).append(": ").append(value).append(' ')
                    .append(Objects.toString(s.get("unit"),"")).append("; ");
        }
        // Product name carries the normalized model; source MODEL metadata is never treated as a fact.
        return "Product/model: "+d.productName()+"\nBrand: "+Objects.toString(d.brand(),"")+"\nCategory: "+categoryWithSynonyms(d.category())
                +"\nVerified specifications: "+verified+"\nUnverified source specifications: "+unverified;
    }
    private static String categoryWithSynonyms(String category) {
        return switch(Objects.toString(category,"")) {
            case "Computer" -> "Computer (máy tính, laptop, PC, máy tính để bàn, desktop)";
            case "Smartphone" -> "Smartphone (điện thoại, điện thoại thông minh, di động)";
            case "Peripheral" -> "Peripheral (thiết bị ngoại vi, màn hình, chuột, bàn phím)";
            case "MobileAccessory" -> "MobileAccessory (phụ kiện di động, sạc dự phòng, pin dự phòng, củ sạc, cáp sạc)";
            default -> Objects.toString(category,"");
        };
    }
    public record Document(long variantId,long productId,String sku,String productName,String brand,String category,
            List<Map<String,Object>> technicalSpecifications,List<Map<String,Object>> dataSources) {
        public Document {technicalSpecifications=List.copyOf(technicalSpecifications);dataSources=List.copyOf(dataSources);}
    }
    public record Snapshot(String scope,String fingerprint,List<Document> documents) { }
}
