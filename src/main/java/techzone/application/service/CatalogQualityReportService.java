package techzone.application.service;

import java.util.*;
import org.springframework.stereotype.Service;
import techzone.infrastructure.CatalogSourceRouter;

/** Current-policy source audit; no catalogue writes, inference or commercial approval. */
@Service
public class CatalogQualityReportService {
	private final CatalogSourceRouter sources;
	private final CatalogImportNormalizer normalizer;
	public CatalogQualityReportService(CatalogSourceRouter sources, CatalogImportNormalizer normalizer) {
		this.sources=sources; this.normalizer=normalizer;
	}
	public Map<String,Object> report(String sourceKey, String location) {
		var feed=sources.load(sourceKey,location);
		var normalized=feed.items().stream().map(item -> normalizer.normalize(item,feed.collectedAt())).toList();
		Map<String,Long> identities=new HashMap<>();
		normalized.forEach(n -> { if (n.item().identityKey()!=null) identities.merge(n.item().identityKey(),1L,Long::sum); });
		List<Map<String,Object>> rows=new ArrayList<>();
		Map<String,Integer> sourceCategories=new TreeMap<>(), eligibleCategories=new TreeMap<>(), reasons=new TreeMap<>();
		Set<String> products=new HashSet<>();
		int eligible=0;
		for (var n:normalized) {
			var item=n.item();
			List<String> review=new ArrayList<>();
			if(n.reviewReason()!=null) review.addAll(List.of(n.reviewReason().split(";")));
			if(item.identityKey()!=null && identities.get(item.identityKey())>1) review.add("SOURCE_SPEC_OR_IDENTITY_CONFLICT");
			String category=item.category()==null ? "UNMAPPED" : item.category();
			sourceCategories.merge(item.sourceMetadata().getOrDefault("sourceCategory",category),1,Integer::sum);
			if(review.isEmpty()) { eligible++; eligibleCategories.merge(category,1,Integer::sum); products.add(item.productIdentityKey()); }
			review.forEach(reason -> reasons.merge(reason,1,Integer::sum));
			var keys=item.specifications().stream().map(CatalogImportItem.Specification::key).toList();
			List<String> important=switch(category) {
				case "Computer" -> List.of("RAM","STORAGE","CPU","GPU","DISPLAY_SIZE","DISPLAY_RESOLUTION");
				case "Smartphone" -> List.of("RAM","STORAGE","SOC","DISPLAY_SIZE","CELLULAR","USB","WIFI");
				case "Peripheral" -> List.of("DISPLAY_SIZE","DISPLAY_RESOLUTION","REFRESH_RATE","PANEL_TYPE","PORTS");
				default -> List.of("RAM","STORAGE","SOC","DISPLAY_SIZE","CELLULAR");
			};
			Map<String,Object> row=new LinkedHashMap<>();
			row.put("sourceItemKey",item.sourceItemKey()); row.put("upstreamModel",item.model()); row.put("productKey",item.productIdentityKey());
			row.put("category",category); row.put("identity",item.identityKey()); row.put("status",review.isEmpty()?"ELIGIBLE_FOR_REVIEW":"REVIEW");
			row.put("reviewReasons",review); row.put("missingImportantSpecs",important.stream().filter(k -> !keys.contains(k)).toList());
			row.put("imageStatus","NO_APPROVED_LICENSED_RASTER"); row.put("technicalEvidenceVerified",false); row.put("provenance",item.sourceMetadata());
			rows.add(row);
		}
		Map<String,Object> result=new LinkedHashMap<>();
		result.put("sourceKey",sourceKey); result.put("contentHash",feed.contentHash()); result.put("normalizationVersion",CatalogImportNormalizer.VERSION);
		result.put("sourceRecords",normalized.size()); result.put("sourceCategoryDistribution",sourceCategories);
		result.put("eligibleProductCount",products.size()); result.put("eligibleVariantCount",eligible); result.put("reviewCount",rows.size()-eligible);
		result.put("eligibleCategoryDistribution",eligibleCategories); result.put("reviewReasonCounts",reasons);
		result.put("commerciallyApprovedByThisReport",0); result.put("approvedImages",0); result.put("items",rows);
		return result;
	}
}
