package techzone.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import techzone.domain.catalog.TechnicalSpec;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.DefaultResourceLoader;
import techzone.infrastructure.CatalogImageValidator;
import techzone.infrastructure.TechZoneFixtureFeedSource;

class CatalogImportNormalizerTest {
	private final CatalogImportNormalizer normalizer = new CatalogImportNormalizer(
			new CatalogImageValidator(new DefaultResourceLoader()));

	private TechZoneFixtureFeedSource.RawItem computer(String source,String model,String cpu,String title) {
		return new TechZoneFixtureFeedSource.RawItem(source,"Atlas",title,model,null,"computer",null,"Technical feed",
				"https://example.test/source/"+source,List.of(),List.of(
						new TechZoneFixtureFeedSource.RawSpecification("RAM","16","GB"),
						new TechZoneFixtureFeedSource.RawSpecification("STORAGE","1","TB"),
						new TechZoneFixtureFeedSource.RawSpecification("CPU",cpu,null),
						new TechZoneFixtureFeedSource.RawSpecification("GPU","GPU One",null),
						new TechZoneFixtureFeedSource.RawSpecification("DISPLAY_SIZE","14","INCH"),
						new TechZoneFixtureFeedSource.RawSpecification("TECHAPI_SLUG",source,null)),
				Map.of("upstreamSlug",source,"base_model_slug",model,"sourceCategory","laptop"));
	}

	@Test
	void separatesProductIdentityFromSkuConfigurationAndIgnoresSourceMetadataInVariantIdentity() {
		var first=normalizer.normalize(computer("a","model-one","CPU One","Same title"),Instant.EPOCH);
		var duplicate=normalizer.normalize(computer("b","model-one","CPU One","Same title"),Instant.EPOCH);
		var cpuVariant=normalizer.normalize(computer("c","model-one","CPU Two","Different config title"),Instant.EPOCH);
		var otherModel=normalizer.normalize(computer("d","model-two","CPU One","Same title"),Instant.EPOCH);
		assertThat(first.reviewReason()).isNull();
		assertThat(first.item().identityKey()).isEqualTo(duplicate.item().identityKey()).isNotEqualTo(cpuVariant.item().identityKey());
		assertThat(first.item().productIdentityKey()).isEqualTo(cpuVariant.item().productIdentityKey()).isNotEqualTo(otherModel.item().productIdentityKey());
		assertThat(first.item().specifications()).filteredOn(s -> s.key().equals("STORAGE")).singleElement().satisfies(s -> assertThat(s.value()).isEqualTo("1000"));
	}

	@Test
	void renewedAndWatchRecordsStayInReviewWithoutAnInventedSubtype() {
		assertThat(normalizer.normalize(computer("renewed","model-one","CPU One","Atlas (Renewed)"),Instant.EPOCH).reviewReason()).contains("CONDITION_POLICY_REVIEW");
		var watch=new TechZoneFixtureFeedSource.RawItem("watch-1","Atlas","Atlas Watch","watch",null,"watch","LTE",null,
				"https://example.test/watch",List.of(),List.of(new TechZoneFixtureFeedSource.RawSpecification("RAM","1","GB")),
				Map.of("upstreamSlug","watch-1","base_model_slug","watch","sourceCategory","watch"));
		var result=normalizer.normalize(watch,Instant.EPOCH);
		assertThat(result.item().category()).isNull();
		assertThat(result.reviewReason()).contains("CATEGORY_MAPPING_REQUIRED:watch");
		assertThat(result.item().sourceMetadata().get("upstreamSlug")).isEqualTo("watch-1");
	}

	@Test
	void storageOptionsDoNotBecomeAnInventedSkuCapacityAndMetadataIsNotTechnicalEvidence() {
		var phone=new TechZoneFixtureFeedSource.RawItem("phone-1","Atlas","Atlas Phone","phone-one",null,"smartphone",null,null,
				"https://example.test/phone",List.of(),List.of(new TechZoneFixtureFeedSource.RawSpecification("STORAGE_OPTIONS","128, 256","GB")),
				Map.of("upstreamSlug","phone-1","base_model_slug","phone-one","sourceCategory","smartphone"));
		var result=normalizer.normalize(phone,Instant.EPOCH);
		assertThat(result.reviewReason()).contains("MISSING_SKU_SPEC:STORAGE","UNRESOLVED_STORAGE_OPTIONS");
		assertThat(result.item().specifications()).noneMatch(s -> s.key().equals("STORAGE"));
		var license=new TechnicalSpec(1,"DATA_LICENSE","CC-BY-SA-4.0",null,"TECHAPI_CC_BY_SA_V1",Instant.EPOCH,true);
		assertThat(license.hasIntentionalVerification()).isFalse();
	}

	@Test
	void hashesLongModelConfigurationIntoDatabaseSafeStableIdentity() {
		List<TechZoneFixtureFeedSource.RawSpecification> specifications = IntStream.range(0, 30)
				.mapToObj(index -> new TechZoneFixtureFeedSource.RawSpecification(
						"FEATURE_" + index, "value-" + index + "-" + "x".repeat(40), null))
				.toList();
		TechZoneFixtureFeedSource.RawItem raw = new TechZoneFixtureFeedSource.RawItem(
				"techapi-long-config", "Atlas", "Atlas Test Product", "MODEL-ONE", null,
				"computer", "Test configuration", "Long configuration regression fixture",
				"https://example.test/catalog/model-one", List.of(), specifications);

		CatalogImportNormalizer.NormalizationResult first = normalizer.normalize(raw, Instant.EPOCH);
		CatalogImportNormalizer.NormalizationResult second = normalizer.normalize(raw, Instant.EPOCH);

		assertThat(first.reviewReason()).isNull();
		assertThat(first.item().identityKey())
				.hasSizeLessThanOrEqualTo(500)
				.startsWith("MODEL:ATLAS|MODEL-ONE|SHA256=")
				.isEqualTo(second.item().identityKey());
	}
}
