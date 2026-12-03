package techzone.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.HashSet;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.DefaultResourceLoader;

class CrawledCatalogSourceTest {
	private final TechZoneFixtureFeedSource source = new TechZoneFixtureFeedSource(
			new ObjectMapper(), new DefaultResourceLoader());

	@Test
	void loadsCompleteCrawledSnapshotWithAllFourCategoriesAndSubtypeMetadata() {
		TechZoneFixtureFeedSource.LoadedFeed feed = source.load("TECHZONE_TGDD_V1",
				"classpath:catalog-import/techzone-crawled-v1-snapshot.json");

		assertThat(feed.items()).hasSize(292);
		assertThat(new HashSet<>(feed.items().stream().map(TechZoneFixtureFeedSource.RawItem::sourceItemKey)
				.toList())).hasSize(292);
		assertThat(new HashSet<>(feed.items().stream().map(TechZoneFixtureFeedSource.RawItem::sku)
				.toList())).hasSize(292);
		assertThat(feed.items()).filteredOn(item -> "Computer".equals(item.category())).hasSize(75);
		assertThat(feed.items()).filteredOn(item -> "Smartphone".equals(item.category())).hasSize(75);
		assertThat(feed.items()).filteredOn(item -> "Peripheral".equals(item.category())).hasSize(82);
		assertThat(feed.items()).filteredOn(item -> "MobileAccessory".equals(item.category())).hasSize(60);
		assertThat(feed.items()).allSatisfy(item -> {
			assertThat(item.sku()).startsWith("TZ-");
			assertThat(item.imageUrls()).isNotEmpty();
			assertThat(item.sourceMetadata()).containsKeys("sourceCategory", "crawledDomain");
			assertThat(item.sourceUrl()).startsWith("https://www.thegioididong.com/");
			assertThat(item.specifications()).anyMatch(spec -> "MODEL".equals(spec.key()));
		});
	}

	@Test
	void rejectsFeedWhenConfiguredSourceKeyDoesNotMatchSnapshot() {
		assertThatThrownBy(() -> source.load("WRONG_SOURCE_KEY",
				"classpath:catalog-import/techzone-crawled-v1-snapshot.json"))
				.isInstanceOf(CatalogSourceFormatException.class)
				.hasMessageContaining("sourceKey");
	}
}
