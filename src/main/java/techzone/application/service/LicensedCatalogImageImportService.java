package techzone.application.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.*;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Service;
import techzone.infrastructure.*;

@Service
public class LicensedCatalogImageImportService {
	private final ObjectMapper mapper;
	private final ResourceLoader resources;
	private final CatalogImageValidator urls;
	private final CatalogApprovalPolicy policy;
	private final LicensedCatalogImageStore store;
	private final LicensedCatalogImageRepository repository;
	public LicensedCatalogImageImportService(ObjectMapper mapper,ResourceLoader resources,CatalogImageValidator urls,
			CatalogApprovalPolicy policy,LicensedCatalogImageStore store,LicensedCatalogImageRepository repository) {
		this.mapper=mapper; this.resources=resources; this.urls=urls; this.policy=policy; this.store=store; this.repository=repository;
	}
	public Result importManifest(String location) throws java.io.IOException {
		byte[] payload;
		try(var in=resources.getResource(location).getInputStream()) { payload=in.readNBytes(2*1024*1024+1); }
		if(payload.length>2*1024*1024) throw new IllegalArgumentException("Image manifest exceeds 2 MiB");
		var manifest=mapper.readValue(payload,LicensedCatalogImageManifest.class);
		if(!"1".equals(manifest.schemaVersion()) || manifest.sourceKey()==null || manifest.sourceKey().isBlank()
				|| manifest.images()==null || manifest.images().isEmpty() || manifest.collectedAt()==null
				|| manifest.reviewedAt()==null || manifest.reviewedAt().isAfter(Instant.now())
				|| manifest.reviewedAt().isBefore(manifest.collectedAt())) throw new IllegalArgumentException("Image manifest needs valid acquisition/review timestamps");
		policy.validate(new CatalogApprovalManifest(manifest.sourceKey(),TechZoneFixtureFeedSource.sha256(payload),List.of(),
				manifest.purpose(),manifest.reviewedBy(),manifest.reviewedAt()));
		repository.requireRightsReviewer(manifest.reviewedBy());
		List<PreparedImage> prepared=new ArrayList<>();
		Set<String> sourceIds=new HashSet<>(), hashes=new HashSet<>();
		for(var image:manifest.images()) {
			if(image.sourceItemKey()==null || image.sourceItemKey().isBlank() || !sourceIds.add(image.sourceItemKey())) throw new IllegalArgumentException("Duplicate/missing image source identity");
			urls.normalizeReference(image.sourceUrl()); urls.normalizeReference(image.licenseUrl());
			String expectedLicenseUrl=switch(Objects.toString(image.licenseCode(),"")) {
				case "CC0-1.0" -> "https://creativecommons.org/publicdomain/zero/1.0/";
				case "CC-BY-4.0" -> "https://creativecommons.org/licenses/by/4.0/";
				case "CC-BY-SA-4.0" -> "https://creativecommons.org/licenses/by-sa/4.0/";
				case "SOURCE-REFERENCE" -> {
					if(!"AUTO_WEB_IMAGE_IMPORT".equals(manifest.reviewedBy()) || !"SYNTHETIC_TEST".equals(manifest.purpose()))
						throw new IllegalArgumentException("Unreviewed source references are only supported by automatic DEMO acquisition");
					yield image.sourceUrl();
				}
				case "TECHZONE-OWNED" -> image.licenseUrl();
				default -> throw new IllegalArgumentException("Unsupported/unreviewed image license");
			};
			if(!expectedLicenseUrl.equals(image.licenseUrl()) || image.attribution()==null || image.attribution().isBlank()
					|| image.rightsEvidence()==null || image.rightsEvidence().isBlank()) throw new IllegalArgumentException("Image rights attribution/evidence is required");
			if(image.bindings()==null || image.bindings().isEmpty()) throw new IllegalArgumentException("Image target binding is required");
			for(var binding:image.bindings()) if(binding.targetSku()==null || binding.targetSku().isBlank() || !Set.of("PRODUCT","VARIANT").contains(binding.scope())) throw new IllegalArgumentException("Image binding must identify a TechZone SKU and PRODUCT/VARIANT scope");
			var raster=store.validate(image.resourceLocation(),image.expectedSha256());
			if(!hashes.add(raster.sha256())) throw new IllegalArgumentException("Duplicate image content requires review");
			prepared.add(new PreparedImage(image,raster,store.publish(raster)));
		}
		return repository.importApproved(manifest,TechZoneFixtureFeedSource.sha256(payload),prepared);
	}
	public record PreparedImage(LicensedCatalogImageManifest.Image image,LicensedCatalogImageStore.Raster raster,String imageUrl) {}
	public record Result(int addedAssets,int addedBindings,int skippedAssets,String manifestHash) {}
}
