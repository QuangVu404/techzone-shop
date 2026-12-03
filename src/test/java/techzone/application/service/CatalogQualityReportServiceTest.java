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
		var service=new CatalogQualityReportService(new CatalogSourceRouter(new TechZoneFixtureFeedSource(mapper,resources),
				new TechApiCatalogSource(mapper,resources)),new CatalogImportNormalizer(new CatalogImageValidator(resources)));
		var report=service.report(TechApiCatalogSource.SOURCE_KEY,"classpath:catalog-import/techapi-products-v1-snapshot.json");
		assertThat(report.get("sourceRecords")).isEqualTo(400);
		assertThat((Integer)report.get("reviewCount")).isGreaterThanOrEqualTo(102);
		assertThat(report.get("commerciallyApprovedByThisReport")).isEqualTo(0);
		@SuppressWarnings("unchecked") var items=(List<Map<String,Object>>)report.get("items");
		assertThat(items).filteredOn(row -> ((Map<?,?>)row.get("provenance")).get("sourceCategory").equals("watch"))
				.hasSize(100).allSatisfy(row -> assertThat(row.get("category")).isEqualTo("UNMAPPED"));
		Files.createDirectories(Path.of("out"));
		mapper.writerWithDefaultPrettyPrinter().writeValue(Path.of("out/techapi-quality-report.json").toFile(),report);
	}
}
