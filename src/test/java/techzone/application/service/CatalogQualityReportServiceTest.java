package techzone.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.DefaultResourceLoader;
import techzone.infrastructure.*;

class CatalogQualityReportServiceTest {
	@Test void auditsActualSnapshotAndWritesReproducibleQualityArtifact() throws Exception {
		var mapper=new ObjectMapper(); var resources=new DefaultResourceLoader();
		var service=new CatalogQualityReportService(new CatalogSourceRouter(new TechZoneFixtureFeedSource(mapper,resources)),
				new CatalogImportNormalizer(new CatalogImageValidator(resources)));
		var report=service.report("TECHZONE_TGDD_V1","classpath:catalog-import/techzone-crawled-v1-snapshot.json");
		assertThat(report.get("sourceRecords")).isEqualTo(292);
		assertThat(report.get("reviewCount")).isEqualTo(0);
		assertThat(report.get("eligibleVariantCount")).isEqualTo(292);
		assertThat(report.get("commerciallyApprovedByThisReport")).isEqualTo(0);
		@SuppressWarnings("unchecked") var items=(List<Map<String,Object>>)report.get("items");
		assertThat(items).hasSize(292).allSatisfy(row -> {
			assertThat(row.get("category")).isIn("Computer","Smartphone","Peripheral","MobileAccessory");
			assertThat(row.get("reviewReason")).isNull();
		});
		Files.createDirectories(Path.of("out"));
		mapper.writerWithDefaultPrettyPrinter().writeValue(Path.of("out/crawled-quality-report.json").toFile(),report);
	}
}
