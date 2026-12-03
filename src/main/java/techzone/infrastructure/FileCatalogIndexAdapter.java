package techzone.infrastructure;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class FileCatalogIndexAdapter implements CatalogIndexAdapter {
	private final CatalogImportRepository repository;
	private final ObjectMapper objectMapper;
	private final Path outputDirectory;
	private final LicensedCatalogImageStore imageStore;

	public FileCatalogIndexAdapter(CatalogImportRepository repository, ObjectMapper objectMapper,
			String outputDirectory) {
		this(repository,objectMapper,outputDirectory,new LicensedCatalogImageStore(new org.springframework.core.io.DefaultResourceLoader(),"out/catalog-images"));
	}

	@org.springframework.beans.factory.annotation.Autowired
	public FileCatalogIndexAdapter(CatalogImportRepository repository,ObjectMapper objectMapper,
			@Value("${techzone.catalog.index.output-dir:out/catalog-index}") String outputDirectory,LicensedCatalogImageStore imageStore) {
		this.repository = repository;
		this.objectMapper = objectMapper;
		this.outputDirectory = Path.of(outputDirectory).toAbsolutePath().normalize();
		this.imageStore=imageStore;
	}

	@Override
	public IndexBuildResult rebuild(String indexKind) throws IOException {
		String kind = indexKind == null ? "" : indexKind.trim().toUpperCase(java.util.Locale.ROOT);
		List<Map<String,Object>> documents = switch (kind) {
			case "TEXT" -> repository.loadTextIndexDocuments().stream().map(this::textDocument).toList();
			case "IMAGE" -> repository.loadImageIndexDocuments().stream().map(this::imageDocument)
					.filter(doc -> !((List<?>)doc.get("imageUrls")).isEmpty()).toList();
			default -> throw new IllegalArgumentException("indexKind must be TEXT or IMAGE");
		};
		List<String> lines = new ArrayList<>();
		for (Map<String,Object> document : documents) {
			lines.add(json(document));
		}
		byte[] content = String.join("\n", lines).concat(lines.isEmpty() ? "" : "\n")
				.getBytes(StandardCharsets.UTF_8);
		Files.createDirectories(outputDirectory);
		Path destination = outputDirectory.resolve(kind.toLowerCase(java.util.Locale.ROOT) + "-index.jsonl");
		Path temporary = Files.createTempFile(outputDirectory, kind.toLowerCase(java.util.Locale.ROOT), ".tmp");
		try {
			Files.write(temporary, content);
			try {
				Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING,
						StandardCopyOption.ATOMIC_MOVE);
			} catch (java.nio.file.AtomicMoveNotSupportedException exception) {
				Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING);
			}
		} finally {
			Files.deleteIfExists(temporary);
		}
		String note=kind.equals("IMAGE") && documents.isEmpty()
				? "NO_APPROVED_LICENSED_RASTER_FOR_ELIGIBLE_VARIANTS: raw URLs and missing/corrupt assets are excluded; no image was inferred or downloaded" : null;
		Map<String,Object> metadata=new LinkedHashMap<>();
		metadata.put("schemaVersion","8B2"); metadata.put("documentCount",documents.size()); metadata.put("note",note);
		metadata.put("rights","Dataset and image rights are carried separately by each document; no application source-code license is inferred");
		Files.writeString(outputDirectory.resolve(kind.toLowerCase(java.util.Locale.ROOT)+"-index.metadata.json"),json(metadata),StandardCharsets.UTF_8);
		return new IndexBuildResult(documents.size(), TechZoneFixtureFeedSource.sha256(content),note);
	}

	private Map<String, Object> textDocument(CatalogImportRepository.IndexDocument source) {
		Map<String, Object> document = common(source);
		document.put("technicalSpecifications",source.technicalSpecifications());
		document.put("text", String.join(" ", source.sku(), source.productName(), safe(source.brand()),
				source.category(), safe(source.specifications())).trim());
		return document;
	}

	Map<String, Object> imageDocument(CatalogImportRepository.ImageIndexDocument source) {
		Map<String, Object> document = common(source.variantId(),source.productId(),source.sku(),source.productName(),source.brand(),source.category(),source.dataSources());
		Map<String,Map<String,Object>> images=new LinkedHashMap<>();
		for(var row:source.images().stream().sorted(java.util.Comparator.comparing(m -> m.get("contentSha256").toString()+m.get("scope"))).toList()) {
			if(!imageStore.isPublishedValid(row.get("imageUrl").toString(),row.get("contentSha256").toString())) continue;
			String hash=row.get("contentSha256").toString();
			var asset=images.computeIfAbsent(hash,ignored -> {
				var copy=new LinkedHashMap<String,Object>(row); copy.remove("scope"); copy.remove("bindingManifestHash");
				copy.put("bindings",new ArrayList<Map<String,Object>>()); return copy;
			});
			@SuppressWarnings("unchecked") var bindings=(List<Map<String,Object>>)asset.get("bindings");
			bindings.add(Map.of("scope",row.get("scope"),"manifestHash",row.get("bindingManifestHash")));
		}
		document.put("images",List.copyOf(images.values()));
		document.put("imageUrls", images.values().stream().map(m -> m.get("imageUrl")).distinct().toList());
		document.put("configurationEvidence",false);
		return document;
	}

	private static Map<String, Object> common(CatalogImportRepository.IndexDocument source) {
		return common(source.variantId(),source.productId(),source.sku(),source.productName(),source.brand(),source.category(),source.dataSources());
	}
	private static Map<String,Object> common(long variantId,long productId,String sku,String productName,String brand,String category,List<Map<String,Object>> sources) {
		Map<String, Object> document = new LinkedHashMap<>();
		document.put("variantId",variantId); document.put("productId",productId); document.put("sku",sku);
		document.put("productName",productName); document.put("brand",brand); document.put("category",category);
		document.put("dataSources",sources);
		return document;
	}

	private String json(Object value) {
		try {
			return objectMapper.writeValueAsString(value);
		} catch (JsonProcessingException exception) {
			throw new IllegalStateException("Index document could not be serialized", exception);
		}
	}

	private static String safe(String value) {
		return value == null ? "" : value;
	}
}
