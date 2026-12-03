package techzone.infrastructure;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.techzone.bootstrap.TechZoneApplication;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import techzone.application.service.*;

@SpringBootTest(classes=TechZoneApplication.class,properties="techzone.catalog.images.root-dir=target/test-licensed-images")
@ActiveProfiles("test")
@AutoConfigureMockMvc
class LicensedCatalogImagesIT {
	private static final String SOURCE="TECHZONE_FIXTURE_V1", IMAGE_SOURCE="TEST_LICENSED_RASTER";
	private static final String HASH="0a2bb171a6753f339f2c795b6e032f2a604562c513d646ffd2952fdcdb7ccd24";
	@Autowired CatalogImportUseCase imports;
	@Autowired LicensedCatalogImageImportService images;
	@Autowired CatalogImportRepository repository;
	@Autowired ObjectMapper mapper;
	@Autowired JdbcTemplate jdbc;
	@Autowired MockMvc mvc;
	@Autowired LicensedCatalogImageStore store;
	@Autowired TechZoneDatabase database;
	@TempDir Path output;

	@BeforeEach void prepare() {
		clean();
		var preview=imports.preview(SOURCE,"classpath:catalog-import/techzone-fixture-v1.json");
		imports.importApproved(preview.batchId(),imports.loadApproval("classpath:catalog-import/techzone-fixture-v1-approval.json"));
		jdbc.update("insert into user_account_role(user_id,role_code) values (1001,'STORE_MANAGER') on conflict do nothing");
	}
	@AfterEach void cleanup() { clean(); jdbc.update("delete from user_account_role where user_id=1001 and role_code='STORE_MANAGER'"); }
	private void clean() {
		jdbc.update("delete from catalog_image_asset where source_key=?",IMAGE_SOURCE);
		jdbc.update("delete from catalog_image where source_key=?",SOURCE);
		jdbc.update("delete from technical_spec where source=?",SOURCE);
		jdbc.update("delete from catalog_commercial_decision where variant_id in(select variant_id from catalog_variant_provenance where source_key=?)",SOURCE);
		jdbc.update("delete from catalog_variant_provenance where source_key=?",SOURCE);
		jdbc.update("delete from catalog_import_item where batch_id in(select batch_id from catalog_import_batch where source_key=?)",SOURCE);
		jdbc.update("delete from catalog_import_batch where source_key=?",SOURCE);
		jdbc.update("delete from product_variant where sku like 'IMP-ATLAS-%'");
		jdbc.update("delete from computer where product_id in(select product_id from product where product_name='TechZone Atlas Import 14')");
		jdbc.update("delete from product where product_name='TechZone Atlas Import 14'");
	}
	private LicensedCatalogImageManifest.Image image(String key,String sku,String scope) {
		return new LicensedCatalogImageManifest.Image(key,"classpath:catalog-images/techzone-device.png",HASH,
				"https://example.test/techzone/original-test-artwork","CC0-1.0","https://creativecommons.org/publicdomain/zero/1.0/",
				"TechZone original geometric test artwork (CC0-1.0)","src/test/resources/catalog-images/LICENSE.md",
				List.of(new LicensedCatalogImageManifest.Binding(sku,scope)));
	}
	private String manifest(List<LicensedCatalogImageManifest.Image> rows) throws Exception {
		Path file=output.resolve(UUID.randomUUID()+".json");
		mapper.writeValue(file.toFile(),new LicensedCatalogImageManifest("1",IMAGE_SOURCE,Instant.parse("2026-11-22T00:00:00Z"),
				"SYNTHETIC_TEST","demo-customer-active",Instant.now().minusSeconds(1),rows));
		return file.toUri().toString();
	}
	@Test void buildsEmptyImageIndexWithAnExplicitReasonInsteadOfUsingLegacyUnlicensedUrls() throws Exception {
		var adapter=new FileCatalogIndexAdapter(repository,mapper,output.toString(),store);
		var result=adapter.rebuild("IMAGE");
		assertThat(result.documentCount()).isZero(); assertThat(result.note()).contains("NO_APPROVED_LICENSED_RASTER");
		assertThat(Files.readString(output.resolve("image-index.jsonl"))).isEmpty();
		assertThat(Files.readString(output.resolve("image-index.metadata.json"))).contains("NO_APPROVED_LICENSED_RASTER");
	}
	@Test void oneModelImageMapsToTwoVariantsRebuildsAndKeepsIndependentRightsAndProvenance() throws Exception {
		String file=manifest(List.of(image("model-art","IMP-ATLAS-16-512","PRODUCT")));
		var imported=images.importManifest(file); var replay=images.importManifest(file);
		assertThat(imported.addedAssets()).isEqualTo(1); assertThat(imported.addedBindings()).isEqualTo(1);
		assertThat(replay.addedAssets()).isZero(); assertThat(replay.addedBindings()).isZero();
		assertThat(images.importManifest(manifest(List.of(image("model-art","IMP-ATLAS-16-512","VARIANT")))).addedBindings()).isEqualTo(1);
		var adapter=new FileCatalogIndexAdapter(repository,mapper,output.toString(),store);
		assertThat(adapter.rebuild("IMAGE").documentCount()).isEqualTo(2);
		String content=Files.readString(output.resolve("image-index.jsonl"));
		assertThat(adapter.rebuild("IMAGE").contentHash()).isEqualTo(TechZoneFixtureFeedSource.sha256(content.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
		for(String line:content.lines().toList()) {
			var row=mapper.readTree(line);
			assertThat(row.get("images").size()).isEqualTo(1); assertThat(row.get("imageUrls").size()).isEqualTo(1);
			assertThat(row.path("configurationEvidence").asBoolean()).isFalse();
			assertThat(row.at("/images/0/license").asText()).isEqualTo("CC0-1.0");
			assertThat(row.at("/images/0/sourceUrl").asText()).isEqualTo("https://example.test/techzone/original-test-artwork");
			assertThat(row.at("/images/0/rightsEvidence").asText()).contains("LICENSE.md");
			assertThat(row.at("/dataSources/0/sourceKey").asText()).isEqualTo(SOURCE);
			mvc.perform(get(row.at("/images/0/imageUrl").asText())).andExpect(status().isOk());
		}
		assertThat(jdbc.queryForObject("select count(*) from compatibility_rule where primary_variant_id in(select variant_id from product_variant where sku like 'IMP-ATLAS-%')",Integer.class)).isZero();
		assertThat(jdbc.queryForObject("select count(*) from technical_spec where source=? and verified_at is not null",Integer.class,SOURCE)).isZero();
		Path published=Path.of("target/test-licensed-images",HASH+".png");
		byte[] original=Files.readAllBytes(published);
		try {
			Files.writeString(published,"corrupt raster");
			assertThat(adapter.rebuild("IMAGE").documentCount()).isZero();
		} finally { Files.write(published,original); }
	}
	@Test void variantScopeDoesNotSpreadToSiblingSkus() throws Exception {
		images.importManifest(manifest(List.of(image("one-config-art","IMP-ATLAS-16-512","VARIANT"))));
		var docs=repository.loadImageIndexDocuments();
		assertThat(docs).hasSize(1); assertThat(docs.getFirst().sku()).isEqualTo("IMP-ATLAS-16-512");
	}
	@Test void rejectsMissingRightsDuplicateContentUnauthorizedReviewAndRollsBackUnknownTargets() throws Exception {
		var valid=image("a","IMP-ATLAS-16-512","PRODUCT");
		var missing=new LicensedCatalogImageManifest.Image("a",valid.resourceLocation(),HASH,valid.sourceUrl(),null,valid.licenseUrl(),valid.attribution(),null,valid.bindings());
		assertThatThrownBy(() -> images.importManifest(manifest(List.of(missing)))).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> images.importManifest(manifest(List.of(valid,image("b","IMP-ATLAS-32-1TB","VARIANT")))))
				.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Duplicate image content");
		assertThatThrownBy(() -> images.importManifest(manifest(List.of(image("unknown","UNKNOWN-SKU","VARIANT")))))
				.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Unknown image target SKU");
		assertThat(jdbc.queryForObject("select count(*) from catalog_image_asset where source_key=?",Integer.class,IMAGE_SOURCE)).isZero();
		jdbc.update("delete from user_account_role where user_id=1001 and role_code='STORE_MANAGER'");
		assertThatThrownBy(() -> images.importManifest(manifest(List.of(valid)))).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("STORE_MANAGER");
	}
	private String webManifest() throws Exception {
		var source=image("web-model","IMP-ATLAS-16-512","PRODUCT");
		var reference=new LicensedCatalogImageManifest.Image(source.sourceItemKey(),source.resourceLocation(),HASH,
				source.sourceUrl(),"SOURCE-REFERENCE",source.sourceUrl(),"Ảnh nguồn tham khảo; không khẳng định cấu hình SKU",
				"Automatic DEMO acquisition receipt; no independent rights review asserted",source.bindings());
		Path file=output.resolve(UUID.randomUUID()+".json");
		mapper.writeValue(file.toFile(),new LicensedCatalogImageManifest("1",IMAGE_SOURCE,Instant.parse("2026-11-22T00:00:00Z"),
				"SYNTHETIC_TEST","AUTO_WEB_IMAGE_IMPORT",Instant.now().minusSeconds(1),List.of(reference)));
		return file.toUri().toString();
	}
	@Test void automaticDemoReferencesNeedNoReviewerAccountAndReplayWithoutChangingBusinessFacts() throws Exception {
		jdbc.update("update catalog_environment set environment='DEMO' where singleton");
		try {
			assertThat(jdbc.queryForObject("select count(*) from user_account where auth_subject='AUTO_WEB_IMAGE_IMPORT'",Integer.class)).isZero();
			String file=webManifest();var added=images.importManifest(file);var replay=images.importManifest(file);
			assertThat(added.addedAssets()).isEqualTo(1);assertThat(added.addedBindings()).isEqualTo(1);
			assertThat(replay.addedAssets()).isZero();assertThat(replay.addedBindings()).isZero();
			assertThat(repository.loadImageIndexDocuments()).hasSize(2);
			assertThat(jdbc.queryForObject("select license_code from catalog_image_asset where source_key=?",String.class,IMAGE_SOURCE)).isEqualTo("SOURCE-REFERENCE");
			assertThat(jdbc.queryForObject("select reviewed_by from catalog_image_asset where source_key=?",String.class,IMAGE_SOURCE)).isEqualTo("AUTO_WEB_IMAGE_IMPORT");
			assertThat(jdbc.queryForObject("select count(*) from technical_spec where source=? and verified_at is not null",Integer.class,SOURCE)).isZero();
			assertThat(jdbc.queryForObject("select count(*) from compatibility_rule where primary_variant_id in(select variant_id from product_variant where sku like 'IMP-ATLAS-%')",Integer.class)).isZero();
		} finally {jdbc.update("update catalog_environment set environment='TEST' where singleton");}
	}
	@Test void automaticWebActorCannotImportIntoTestOrProductionDatabases() throws Exception {
		String file=webManifest();
		assertThatThrownBy(()->images.importManifest(file)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("DEMO");
		jdbc.update("update catalog_environment set environment='PRODUCTION' where singleton");
		try {assertThatThrownBy(()->images.importManifest(file)).isInstanceOf(IllegalArgumentException.class);}
		finally {jdbc.update("update catalog_environment set environment='TEST' where singleton");}
		assertThat(jdbc.queryForObject("select count(*) from catalog_image_asset where source_key=?",Integer.class,IMAGE_SOURCE)).isZero();
	}
	@Test void productionProfileCannotUseAutomaticWebActorEvenAgainstDemoDatabase() {
		jdbc.update("update catalog_environment set environment='DEMO' where singleton");
		try {
			var env=new org.springframework.mock.env.MockEnvironment();env.setActiveProfiles("demo","production");
			var production=new LicensedCatalogImageRepository(database,new CatalogApprovalPolicy(database,env));
			assertThatThrownBy(()->production.requireRightsReviewer("AUTO_WEB_IMAGE_IMPORT")).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("non-production");
		} finally {jdbc.update("update catalog_environment set environment='TEST' where singleton");}
	}
}
