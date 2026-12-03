package techzone.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.HashSet;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.DefaultResourceLoader;

class TechApiCatalogSourceTest {
	private final TechApiCatalogSource source = new TechApiCatalogSource(
			new ObjectMapper(), new DefaultResourceLoader());

	@Test
	void preservesFourHundredSourceRecordsWithoutClaimingTheyAreApprovedVariants() {
		TechZoneFixtureFeedSource.LoadedFeed feed = source.load(TechApiCatalogSource.SOURCE_KEY,
				"classpath:catalog-import/techapi-products-v1-snapshot.json");

		assertThat(feed.items()).hasSize(400);
		assertThat(new HashSet<>(feed.items().stream().map(TechZoneFixtureFeedSource.RawItem::sourceItemKey)
				.toList())).hasSize(400);
		assertThat(feed.items()).filteredOn(item -> "computer".equals(item.category())).hasSize(100);
		assertThat(feed.items()).filteredOn(item -> "smartphone".equals(item.category())).hasSize(100);
		assertThat(feed.items()).filteredOn(item -> "peripheral".equals(item.category())).hasSize(100);
		assertThat(feed.items()).filteredOn(item -> "watch".equals(item.category())).hasSize(100);
		assertThat(feed.items()).allSatisfy(item -> {
			assertThat(item.sku()).isNull();
			assertThat(item.imageUrls()).isEmpty();
			assertThat(item.sourceMetadata()).containsKeys("upstreamSlug","revision","sourceUrls","license","changes");
			assertThat(item.sourceUrl()).startsWith("https://raw.githubusercontent.com/GetTechAPI/TechAPI/");
			assertThat(item.specifications()).anyMatch(spec -> "DATA_LICENSE".equals(spec.key())
					&& "CC-BY-SA-4.0".equals(spec.value()));
		});
	}

	@Test
	void rejectsSnapshotThatDropsShareAlikeAttribution() {
		assertThatThrownBy(() -> source.load(TechApiCatalogSource.SOURCE_KEY,
				"classpath:catalog-import/techapi-products-v1-invalid.json"))
				.isInstanceOf(CatalogSourceFormatException.class)
				.hasMessageContaining("CC-BY-SA-4.0");
	}
}
