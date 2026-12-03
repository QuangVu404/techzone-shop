package techzone.infrastructure;

import static org.assertj.core.api.Assertions.*;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.DefaultResourceLoader;

class LicensedCatalogImageStoreTest {
	@TempDir Path output;
	private static final String HASH="0a2bb171a6753f339f2c795b6e032f2a604562c513d646ffd2952fdcdb7ccd24";
	@Test void decodesOriginalRasterAndPublishesByContentHash() throws Exception {
		var store=new LicensedCatalogImageStore(new DefaultResourceLoader(),output.toString());
		var raster=store.validate("classpath:catalog-images/techzone-device.png",HASH);
		assertThat(raster.width()).isEqualTo(96); assertThat(raster.height()).isEqualTo(64);
		assertThat(raster.mediaType()).isEqualTo("image/png");
		assertThat(store.publish(raster)).isEqualTo(store.publish(raster));
		assertThat(output.resolve(HASH+".png")).exists();
	}
	@Test void rejectsRemoteDownloadWrongHashAndNonRasterInput() throws Exception {
		var store=new LicensedCatalogImageStore(new DefaultResourceLoader(),output.toString());
		assertThatThrownBy(() -> store.validate("https://example.test/photo.png",HASH)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> store.validate("classpath:catalog-images/techzone-device.png","0".repeat(64))).isInstanceOf(IllegalArgumentException.class);
		byte[] notRaster=new DefaultResourceLoader().getResource("classpath:catalog-images/LICENSE.md").getContentAsByteArray();
		assertThatThrownBy(() -> store.validate("classpath:catalog-images/LICENSE.md",TechZoneFixtureFeedSource.sha256(notRaster)))
				.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Invalid raster");
		assertThatThrownBy(() -> new CatalogImageValidator(new DefaultResourceLoader()).normalize("/../secret.png")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new CatalogImageValidator(new DefaultResourceLoader()).normalizeReference("https://user:pass@example.test/photo.png")).isInstanceOf(IllegalArgumentException.class);
	}
}
