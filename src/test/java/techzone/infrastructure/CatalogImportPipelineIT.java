package techzone.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.techzone.bootstrap.TechZoneApplication;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import techzone.application.service.CatalogApprovalManifest;
import techzone.application.service.CatalogImportPreview;
import techzone.application.service.CatalogImportResult;
import techzone.application.service.CatalogImportUseCase;
import techzone.application.service.CatalogIndexRefreshResult;
import techzone.application.service.CatalogIndexRefreshService;
import techzone.application.service.SearchUseCase;
import techzone.domain.catalog.ProductVariant;
import techzone.domain.discovery.SearchRequest;
import org.springframework.mock.env.MockEnvironment;
import java.math.BigDecimal;

@SpringBootTest(classes = TechZoneApplication.class, webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@ActiveProfiles("test")
@Import(CatalogImportPipelineIT.IndexTestConfiguration.class)
class CatalogImportPipelineIT {
	private static final String SOURCE_KEY = "TECHZONE_FIXTURE_V1";
	private static final String SOURCE = "classpath:catalog-import/techzone-fixture-v1.json";
	private static final String APPROVAL = "classpath:catalog-import/techzone-fixture-v1-approval.json";
	private static final String UPDATE_SOURCE = "classpath:catalog-import/techzone-fixture-v1-update.json";
	private static final String UPDATE_APPROVAL = "classpath:catalog-import/techzone-fixture-v1-update-approval.json";
	private static final String OLDER_SOURCE = "classpath:catalog-import/techzone-fixture-v1-race-older.json";
	private static final String OLDER_APPROVAL = "classpath:catalog-import/techzone-fixture-v1-race-older-approval.json";
	private static final String NEWER_SOURCE = "classpath:catalog-import/techzone-fixture-v1-race-newer.json";
	private static final String NEWER_APPROVAL = "classpath:catalog-import/techzone-fixture-v1-race-newer-approval.json";
	private static final String CATEGORY_SOURCE = "classpath:catalog-import/techzone-fixture-v1-category-change.json";
	private static final String TECHAPI_SOURCE_KEY = "TECHAPI_CC_BY_SA_V1";
	private static final String TECHAPI_SOURCE = "classpath:catalog-import/techapi-products-v1-snapshot.json";
	private static final String TECHAPI_APPROVAL = "classpath:catalog-import/techapi-products-v1-approval.json";

	@Autowired
	private CatalogImportUseCase imports;
	@Autowired
	private CatalogIndexRefreshService indexes;
	@Autowired
	private SearchUseCase search;
	@Autowired
	private JdbcTemplate jdbc;
	@Autowired
	private ToggleIndexAdapter indexAdapter;
	@Autowired
	private TechZoneDatabase database;
	@Autowired
	private com.fasterxml.jackson.databind.ObjectMapper objectMapper;
	@Autowired
	private CatalogRepository catalog;
	@Autowired
	private CartRepository carts;
	@Autowired
	private CatalogImportRepository importRepository;
	@Autowired
	private techzone.application.service.TechnicalSpecVerificationService verification;

	@Test
	void technicalVerificationChecksActorAndCurrentValueAndRemediationProtectsAttestedEvidence() throws Exception {
		importBaseFeed();
		var specs = jdbc.queryForList("select technical_spec_id from technical_spec where source=? order by technical_spec_id limit 2", Long.class, SOURCE_KEY);
		long validId = specs.getFirst();
		var row = jdbc.queryForMap("select * from technical_spec where technical_spec_id=?", validId);
		assertThatThrownBy(() -> verification.verify(validId, (String)row.get("spec_value"), (String)row.get("unit"),
				"demo-customer-active", "Manufacturer manual reviewed"))
				.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Technical reviewer");
		jdbc.update("insert into user_account_role(user_id,role_code) values (1001,'TECHNICIAN')");
		try {
			assertThatThrownBy(() -> verification.verify(validId, "stale value", null, "demo-customer-active", "Manual"))
					.isInstanceOf(IllegalStateException.class);
			assertThat(jdbc.queryForObject("select verified_at from technical_spec where technical_spec_id=?", Timestamp.class, validId)).isNull();
			verification.verify(validId, (String)row.get("spec_value"), (String)row.get("unit"), "demo-customer-active", "Manufacturer manual reviewed");
			assertThat(catalog.findTechnicalSpecs(((Number)row.get("variant_id")).longValue()))
					.filteredOn(spec -> spec.getId() == validId).singleElement()
					.satisfies(spec -> assertThat(spec.hasIntentionalVerification()).isTrue());
			long erroneousId = specs.get(1);
			jdbc.update("update technical_spec set verified_at=? where technical_spec_id=?", Timestamp.from(Instant.parse("2026-11-22T09:00:00Z")), erroneousId);
			// Without explicit attestation, even a collection-shaped timestamp is left untouched.
			String sql = java.nio.file.Files.readString(java.nio.file.Path.of("tools/remediate-techapi-verification.sql"));
			jdbc.execute(sql);
			assertThat(jdbc.queryForObject("select verified_at from technical_spec where technical_spec_id=?", Timestamp.class, erroneousId)).isNotNull();
			for (long id : specs) jdbc.update("""
					insert into catalog_verified_at_correction(technical_spec_id,expected_variant_id,expected_source,
					expected_key,expected_value,expected_unit,expected_verified_at,reviewed_by,reviewed_at,evidence)
					select technical_spec_id,variant_id,source,spec_key,spec_value,unit,verified_at,'demo-customer-active',now(),
					'Controlled regression: known erroneous import timestamp' from technical_spec where technical_spec_id=?
					""", id);
			jdbc.execute(sql);
			jdbc.execute(sql);
			assertThat(jdbc.queryForObject("select verified_at from technical_spec where technical_spec_id=?", Timestamp.class, validId)).isNotNull();
			assertThat(jdbc.queryForObject("select verified_at from technical_spec where technical_spec_id=?", Timestamp.class, erroneousId)).isNull();
			assertThat(jdbc.queryForObject("select count(*) from catalog_verified_at_correction where applied_at is not null", Integer.class)).isEqualTo(1);
		} finally {
			jdbc.update("delete from user_account_role where user_id=1001 and role_code='TECHNICIAN'");
		}
	}

	@Test
	void collectedSpecificationsStayUnverifiedAndFeedUpdatesPreserveReviewedFacts() {
		importBaseFeed();
		assertThat(jdbc.queryForObject("select count(*) from technical_spec where source=? and verified_at is not null",
				Integer.class, SOURCE_KEY)).isZero();
		long id = jdbc.queryForObject("""
				select technical_spec_id from technical_spec s join product_variant v using(variant_id)
				where v.sku='IMP-ATLAS-32-1TB' and s.source=? and s.spec_key='RAM'
				""", Long.class, SOURCE_KEY);
		Timestamp verified = Timestamp.from(Instant.parse("2026-11-23T10:30:00Z"));
		jdbc.update("update technical_spec set verified_at=? where technical_spec_id=?", verified, id);
		long variant = jdbc.queryForObject("select variant_id from technical_spec where technical_spec_id=?", Long.class, id);
		long balance = database.nextId();
		long rule = database.nextId();
		jdbc.update("""
				insert into inventory_balance(inventory_balance_id,variant_id,warehouse_code,available_qty,reserved_qty,allocated_qty,reorder_threshold,updated_at)
				values (?,?,'GOVERNANCE-TEST',7,0,0,1,now())
				""", balance, variant);
		jdbc.update("""
				insert into compatibility_rule(rule_id,is_approved,rule_type,rationale,verified_at,primary_variant_id,accessory_variant_id)
				values (?,true,'TEST','Independent TechZone rule',now(),?,3004)
				""", rule, variant);
		var balanceBefore = jdbc.queryForMap("select * from inventory_balance where inventory_balance_id=?", balance);
		var ruleBefore = jdbc.queryForMap("select * from compatibility_rule where rule_id=?", rule);
		var update = imports.preview(SOURCE_KEY, UPDATE_SOURCE);
		imports.importApproved(update.batchId(), imports.loadApproval(UPDATE_APPROVAL));
		assertThat(jdbc.queryForObject("select verified_at from technical_spec where technical_spec_id=?",
				Timestamp.class, id)).isEqualTo(verified);
		assertThat(jdbc.queryForObject("select count(*) from technical_spec where source=? and verified_at is not null",
				Integer.class, SOURCE_KEY)).isEqualTo(1);
		assertThat(jdbc.queryForMap("select * from inventory_balance where inventory_balance_id=?", balance)).isEqualTo(balanceBefore);
		assertThat(jdbc.queryForMap("select * from compatibility_rule where rule_id=?", rule)).isEqualTo(ruleBefore);
		assertThat(jdbc.queryForObject("select price from product_variant where variant_id=?", BigDecimal.class, variant)).isEqualByComparingTo("27990000");
		jdbc.update("delete from catalog_commercial_decision where variant_id=?", variant);
		assertThat(catalog.findVariantById(variant)).isNull(); // Legacy internal fixture also needs a decision.
	}

	@Test
	void technicalVerificationAfterPreviewPreventsAConflictingFeedUpdate() {
		importBaseFeed();
		var update = imports.preview(SOURCE_KEY, OLDER_SOURCE);
		jdbc.update("""
				update technical_spec set verified_at=now() where source=? and spec_key='CPU'
				and variant_id=(select variant_id from product_variant where sku='IMP-ATLAS-32-1TB')
				""", SOURCE_KEY);
		var result = imports.importApproved(update.batchId(), imports.loadApproval(OLDER_APPROVAL));
		assertThat(result.updatedCount()).isZero();
		assertThat(result.reviewCount()).isEqualTo(1);
		assertThat(imports.preview(SOURCE_KEY, NEWER_SOURCE).items().getFirst().reviewReason()).contains("LIVE_SPEC_CONFLICT");
		assertThat(jdbc.queryForObject("""
				select spec_value from technical_spec s join product_variant v using(variant_id)
				where v.sku='IMP-ATLAS-32-1TB' and s.source=? and s.spec_key='CPU'
				""", String.class, SOURCE_KEY)).isEqualTo("Intel Core Ultra 7");
	}

	@Test
	void syntheticCommerceRequiresBothProfileAndDatabaseAndCannotLeakThroughCartOrIndex() {
		var preview = imports.preview(TECHAPI_SOURCE_KEY, TECHAPI_SOURCE);
		var manifest = imports.loadApproval(TECHAPI_APPROVAL);
		imports.importApproved(preview.batchId(), manifest);
		long variant = jdbc.queryForObject("select variant_id from product_variant where sku='TZ-TA-CMP-228FB7AB07'", Long.class);
		jdbc.update("insert into cart_item(cart_item_id,quantity,unit_price_snapshot,added_at,cart_id,variant_id) values (?,1,19700000,now(),1301,?)",
				database.nextId(), variant);
		var productionPolicy = new CatalogApprovalPolicy(database, new MockEnvironment());
		var productionCatalog = new CatalogRepository(database, productionPolicy);
		assertThat(productionCatalog.findVariantById(variant)).isNull();
		assertThat(productionCatalog.findVariantsByIds(List.of(variant))).isEmpty();
		assertThat(productionCatalog.findProductDetails(jdbc.queryForObject(
				"select product_id from product_variant where variant_id=?", Long.class, variant))).isNull();
		assertThat(productionCatalog.countVariants(SearchRequest.forCatalog("Acer Chromebook 14", Map.of(), "name_asc", 0, 10))).isZero();
		try {
			jdbc.update("update catalog_environment set environment='PRODUCTION'");
			assertThatThrownBy(() -> imports.importApproved(preview.batchId(), manifest))
					.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("test/demo database");
			assertThat(catalog.findVariantById(variant)).isNull();
			assertThat(importRepository.loadTextIndexDocuments()).noneMatch(doc -> doc.variantId() == variant);
			assertThat(carts.findById(1301).getItems()).filteredOn(item -> item.getVariant().getVariantId() == variant)
					.allSatisfy(item -> assertThat(item.getVariant().getProduct().isActive()).isFalse());
		} finally {
			jdbc.update("update catalog_environment set environment='TEST'");
			jdbc.update("delete from cart_item where variant_id=?", variant);
		}
		assertThat(jdbc.queryForObject("select count(*) from catalog_commercial_decision where decision='SYNTHETIC_TEST'", Integer.class)).isEqualTo(198);
		assertThat(jdbc.queryForObject("select count(*) from catalog_commercial_decision where decision='APPROVED'", Integer.class)).isZero();
		jdbc.update("delete from catalog_commercial_decision where variant_id=?", variant);
		assertThat(catalog.findVariantById(variant)).isNull(); // Legacy TechAPI without a decision is REVIEW even in demo.
	}

	@Test
	void newProductionSkusRequireIndependentReviewAndKeepSaleDecisionsPerVariant() {
		var preview = imports.preview(SOURCE_KEY, SOURCE);
		var fixture = imports.loadApproval(APPROVAL);
		var second = fixture.approvals().get(1);
		var inactive = new CatalogApprovalManifest.Approval(second.sourceItemKey(),true,null,
				second.price(),null,second.warrantyMonths(),false);
		var production = new CatalogApprovalManifest(fixture.sourceKey(),fixture.contentHash(),
				List.of(fixture.approvals().getFirst(),inactive),"PRODUCTION","demo-customer-active",Instant.now().minusSeconds(1));
		jdbc.update("insert into user_account_role(user_id,role_code) values (1001,'SALES_STAFF')");
		try {
			var invalidTime = new CatalogApprovalManifest(production.sourceKey(),production.contentHash(),production.approvals(),
					"PRODUCTION",production.reviewedBy(),preview.collectedAt().minusSeconds(1));
			assertThatThrownBy(() -> imports.importApproved(preview.batchId(), invalidTime))
					.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("predate");
			assertThat(imports.importApproved(preview.batchId(),production).addedCount()).isEqualTo(2);
			long activeId = jdbc.queryForObject("select variant_id from product_variant where sku='IMP-ATLAS-16-512'", Long.class);
			long inactiveId = jdbc.queryForObject("select variant_id from product_variant where sku='IMP-ATLAS-32-1TB'", Long.class);
			var productionCatalog = new CatalogRepository(database,new CatalogApprovalPolicy(database,new MockEnvironment()));
			assertThat(productionCatalog.findVariantById(activeId)).isNotNull();
			assertThat(productionCatalog.findVariantById(inactiveId)).isNull();
			assertThat(jdbc.queryForObject("select count(*) from catalog_commercial_decision where decision='APPROVED'",Integer.class)).isEqualTo(2);
		} finally {
			jdbc.update("delete from user_account_role where user_id=1001 and role_code='SALES_STAFF'");
		}
	}

	@Test
	void independentCommercialApprovalValidatesReviewerAndCanApproveOnlySelectedExistingSkus() {
		var preview = imports.preview(TECHAPI_SOURCE_KEY, TECHAPI_SOURCE);
		var synthetic = imports.loadApproval(TECHAPI_APPROVAL);
		imports.importApproved(preview.batchId(), synthetic);
		var first = synthetic.approvals().getFirst();
		var decision = new CatalogApprovalManifest.Approval(first.sourceItemKey(), true, first.assignedSku(),
				new BigDecimal("25000000"), null, 36, true);
		var production = new CatalogApprovalManifest(synthetic.sourceKey(), synthetic.contentHash(), List.of(decision),
				"PRODUCTION", "demo-customer-active", Instant.now().minusSeconds(1));
		assertThatThrownBy(() -> imports.approveCommerce(preview.batchId(), production))
				.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("reviewer");
		jdbc.update("insert into user_account_role(user_id,role_code) values (1001,'SALES_STAFF')");
		try {
			assertThat(imports.approveCommerce(preview.batchId(), production)).isEqualTo(1);
			assertThat(imports.approveCommerce(preview.batchId(), production)).isEqualTo(1);
			assertThat(imports.importApproved(preview.batchId(), synthetic).replay()).isTrue();
			long variant = jdbc.queryForObject("select variant_id from product_variant where sku=?", Long.class, first.assignedSku());
			assertThat(new CatalogRepository(database, new CatalogApprovalPolicy(database, new MockEnvironment())).findVariantById(variant)).isNotNull();
			assertThat(jdbc.queryForObject("select price from product_variant where variant_id=?", BigDecimal.class, variant)).isEqualByComparingTo("25000000");
			assertThat(jdbc.queryForObject("select count(*) from catalog_commercial_decision where decision='APPROVED'", Integer.class)).isEqualTo(1);
			assertThat(jdbc.queryForObject("select count(*) from technical_spec where source=? and verified_at is not null", Integer.class, TECHAPI_SOURCE_KEY)).isZero();
		} finally {
			jdbc.update("delete from user_account_role where user_id=1001 and role_code='SALES_STAFF'");
		}
	}

	@Test
	void missingCommercialFieldsRollBackTheWholeNewSkuImport() {
		var preview = imports.preview(SOURCE_KEY, SOURCE);
		var manifest = imports.loadApproval(APPROVAL);
		var first = manifest.approvals().get(1);
		var invalid = new CatalogApprovalManifest(manifest.sourceKey(), manifest.contentHash(), List.of(
				manifest.approvals().getFirst(),
				new CatalogApprovalManifest.Approval(first.sourceItemKey(),true,first.assignedSku(),null,null,null,null)),
				"SYNTHETIC_TEST",null,null);
		assertThatThrownBy(() -> imports.importApproved(preview.batchId(), invalid)).isInstanceOf(IllegalArgumentException.class);
		assertThat(jdbc.queryForObject("select count(*) from catalog_variant_provenance where source_key=?", Integer.class, SOURCE_KEY)).isZero();
		assertThat(imports.preview(SOURCE_KEY, SOURCE).status()).isEqualTo("PREVIEWED");
	}

	@BeforeEach
	void prepare() {
		indexAdapter.fail.set(false);
		clean();
	}

	@Test
	void currentNormalizationDoesNotReuseOrReplayLegacyCachedPreviews() {
		var legacy=importBaseFeed();
		jdbc.update("update catalog_import_batch set normalization_version='LEGACY_8B1' where batch_id=?",legacy.batchId());
		assertThatThrownBy(() -> imports.importApproved(legacy.batchId(),imports.loadApproval(APPROVAL)))
				.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Legacy normalization");
		var current=imports.preview(SOURCE_KEY,SOURCE);
		assertThat(current.batchId()).isNotEqualTo(legacy.batchId());
		assertThat(current.contentHash()).isEqualTo(legacy.contentHash());
		assertThat(jdbc.queryForObject("select normalization_version from catalog_import_batch where batch_id=?",String.class,current.batchId())).isEqualTo("8B2");
	}

	@Test
	void concurrentNewVariantsOfOneModelCreateOnlyOneProduct() throws Exception {
		var base=imports.loadApproval(APPROVAL);
		var original=objectMapper.readTree(new org.springframework.core.io.ClassPathResource("catalog-import/techzone-fixture-v1.json").getInputStream());
		var previews=new java.util.ArrayList<CatalogImportPreview>();
		for(int index=0;index<2;index++) {
			var feed=original.deepCopy();
			var one=objectMapper.createArrayNode().add(original.get("items").get(index));
			((com.fasterxml.jackson.databind.node.ObjectNode)feed).set("items",one);
			var path=java.nio.file.Files.createTempFile(java.nio.file.Path.of("target"),"one-variant-",".json");
			objectMapper.writeValue(path.toFile(),feed);
			previews.add(imports.preview(SOURCE_KEY,path.toUri().toString()));
		}
		var start=new CountDownLatch(1);
		var workers=Executors.newFixedThreadPool(2);
		try {
			var futures=new java.util.ArrayList<Future<CatalogImportResult>>();
			for(var preview:previews) futures.add(workers.submit(() -> {
				start.await(); return imports.importApproved(preview.batchId(),new CatalogApprovalManifest(SOURCE_KEY,preview.contentHash(),base.approvals(),"SYNTHETIC_TEST",null,null));
			}));
			start.countDown();
			for(var result:futures) assertThat(result.get(20,TimeUnit.SECONDS).addedCount()).isEqualTo(1);
		} finally { workers.shutdownNow(); workers.awaitTermination(5,TimeUnit.SECONDS); }
		assertThat(jdbc.queryForObject("select count(distinct product_id) from product_variant where sku like 'IMP-ATLAS-%'",Integer.class)).isEqualTo(1);
		assertThat(jdbc.queryForObject("select count(*) from product_variant where sku like 'IMP-ATLAS-%'",Integer.class)).isEqualTo(2);
	}

	@Test
	void differentModelsWithTheSameDisplayNameDoNotShareAProductAndModelChangesNeedReview() throws Exception {
		var resource=new org.springframework.core.io.ClassPathResource("catalog-import/techzone-fixture-v1.json");
		var feed=objectMapper.readTree(resource.getInputStream());
		((com.fasterxml.jackson.databind.node.ObjectNode)feed.get("items").get(1)).put("model","Another Model");
		var path=java.nio.file.Files.createTempFile(java.nio.file.Path.of("target"),"different-model-",".json");
		objectMapper.writeValue(path.toFile(),feed);
		var preview=imports.preview(SOURCE_KEY,path.toUri().toString());
		var base=imports.loadApproval(APPROVAL);
		var approval=new CatalogApprovalManifest(SOURCE_KEY,preview.contentHash(),base.approvals(),"SYNTHETIC_TEST",null,null);
		assertThat(imports.importApproved(preview.batchId(),approval).addedCount()).isEqualTo(2);
		assertThat(jdbc.queryForObject("select count(distinct product_id) from product_variant where sku like 'IMP-ATLAS-%'",Integer.class)).isEqualTo(2);
		var changed=imports.preview(SOURCE_KEY,NEWER_SOURCE);
		assertThat(changed.items().getFirst().reviewReason()).contains("PRODUCT_MODEL_IDENTITY_REVIEW");
	}

	@AfterEach
	void cleanUp() {
		clean();
	}

	@Test
	void previewsApprovesImportsAndReplaysOneBatchWithoutDuplicateSku() {
		CatalogImportPreview preview = imports.preview(SOURCE_KEY, SOURCE);

		assertThat(preview.addCount()).isEqualTo(2);
		assertThat(preview.updateCount()).isZero();
		assertThat(preview.skipCount()).isZero();
		assertThat(preview.reviewCount()).isEqualTo(4);
		assertThat(preview.items()).filteredOn(item -> "REVIEW".equals(item.action()))
				.extracting(CatalogImportPreview.PreviewItem::reviewReason)
				.anyMatch(reason -> reason.contains("SOURCE_SPEC_OR_IDENTITY_CONFLICT"))
				.anyMatch(reason -> reason.contains("MISSING_VARIANT_IDENTITY"))
				.anyMatch(reason -> reason.contains("INVALID_IMAGE"));
		CatalogImportPreview.PreviewItem oneTerabyte = preview.items().stream()
				.filter(item -> "atlas-14-32-1tb".equals(item.sourceItemKey())).findFirst().orElseThrow();
		assertThat(oneTerabyte.normalized().brand()).isEqualTo("TechZone");
		assertThat(oneTerabyte.normalized().category()).isEqualTo("Computer");
		assertThat(oneTerabyte.normalized().specifications())
				.anySatisfy(spec -> {
					assertThat(spec.key()).isEqualTo("STORAGE");
					assertThat(spec.value()).isEqualTo("1000");
					assertThat(spec.unit()).isEqualTo("GB");
				});

		CatalogApprovalManifest approval = imports.loadApproval(APPROVAL);
		CatalogImportResult imported = imports.importApproved(preview.batchId(), approval);
		assertThatThrownBy(() -> imports.importApproved(preview.batchId(),
				new CatalogApprovalManifest("ANOTHER_SOURCE", approval.contentHash(), approval.approvals())))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("immutable source batch");
		assertThatThrownBy(() -> imports.importApproved(preview.batchId(),
				new CatalogApprovalManifest(approval.sourceKey(), "0".repeat(64), approval.approvals())))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("immutable source batch");
		CatalogImportResult replay = imports.importApproved(preview.batchId(), approval);

		assertThat(imported.addedCount()).isEqualTo(2);
		assertThat(imported.reviewCount()).isEqualTo(4);
		assertThat(replay.replay()).isTrue();
		assertThat(replay.addedCount()).isEqualTo(2);
		assertThat(jdbc.queryForObject("select count(*) from product_variant where sku like 'IMP-ATLAS-%'",
				Integer.class)).isEqualTo(2);
		assertThat(jdbc.queryForObject("""
				select count(distinct product_id) from product_variant where sku like 'IMP-ATLAS-%'
				""", Integer.class)).isEqualTo(1);
		assertThat(jdbc.queryForObject("""
				select count(*) from inventory_balance where variant_id in
				(select variant_id from product_variant where sku like 'IMP-ATLAS-%')
				""", Integer.class)).isZero();
		assertThat(jdbc.queryForObject("""
				select count(*) from compatibility_rule where primary_variant_id in
				(select variant_id from product_variant where sku like 'IMP-ATLAS-%')
				or accessory_variant_id in (select variant_id from product_variant where sku like 'IMP-ATLAS-%')
				""", Integer.class)).isZero();
		assertThat(jdbc.queryForObject("""
				select count(*) from catalog_variant_provenance where source_key=? and collected_at=?
				""", Integer.class, SOURCE_KEY, java.sql.Timestamp.from(preview.collectedAt()))).isEqualTo(2);

		List<ProductVariant> found = search.execute(SearchRequest.forCatalog(
				"Atlas Import 14", Map.of(), "name_asc", 0, 10));
		assertThat(found).extracting(ProductVariant::getSku)
				.containsExactly("IMP-ATLAS-16-512", "IMP-ATLAS-32-1TB");
		CatalogImportPreview replayPreview = imports.preview(SOURCE_KEY, SOURCE);
		assertThat(replayPreview.batchId()).isEqualTo(preview.batchId());
		assertThat(replayPreview.status()).isEqualTo("IMPORTED");

		CatalogImportPreview changed = imports.preview(SOURCE_KEY, UPDATE_SOURCE);
		assertThat(changed.addCount()).isEqualTo(1);
		assertThat(changed.updateCount()).isEqualTo(1);
		assertThat(changed.skipCount()).isEqualTo(1);
		assertThat(changed.reviewCount()).isZero();
		CatalogImportResult changedResult = imports.importApproved(changed.batchId(),
				imports.loadApproval(UPDATE_APPROVAL));
		assertThat(changedResult.updatedCount()).isEqualTo(1);
		assertThat(changedResult.skippedCount()).isEqualTo(1);
		assertThat(changedResult.reviewCount()).isEqualTo(1);
		assertThat(jdbc.queryForObject("select count(*) from product_variant where sku='IMP-ATLAS-64-2TB'",
				Integer.class)).isZero();
		assertThat(jdbc.queryForObject("select price from product_variant where sku='IMP-ATLAS-32-1TB'",
				java.math.BigDecimal.class)).isEqualByComparingTo("27990000.00");
	}

	@Test
	void rejectsAnOlderBatchAfterANewerBatchWithoutOverwritingLiveProvenance() {
		importBaseFeed();
		CatalogImportPreview older = imports.preview(SOURCE_KEY, OLDER_SOURCE);
		CatalogImportPreview newer = imports.preview(SOURCE_KEY, NEWER_SOURCE);
		assertThat(older.updateCount()).isEqualTo(1);
		assertThat(newer.updateCount()).isEqualTo(1);

		CatalogImportResult newestResult = imports.importApproved(newer.batchId(), imports.loadApproval(NEWER_APPROVAL));
		CatalogImportResult staleResult = imports.importApproved(older.batchId(), imports.loadApproval(OLDER_APPROVAL));

		assertThat(newestResult.updatedCount()).isEqualTo(1);
		assertThat(staleResult.updatedCount()).isZero();
		assertThat(staleResult.reviewCount()).isEqualTo(1);
		assertNewerSourceState(newer);
		assertThat(jdbc.queryForObject("select approval_status from catalog_import_item where batch_id=?",
				String.class, older.batchId())).isEqualTo("NOT_APPROVED");
		assertThat(jdbc.queryForObject("select review_reason from catalog_import_item where batch_id=?",
				String.class, older.batchId())).contains("STALE_SOURCE_RECORD");
	}

	@Test
	void serializesConcurrentOlderAndNewerImportsAndKeepsTheNewestSourceRecord() throws Exception {
		importBaseFeed();
		CatalogImportPreview older = imports.preview(SOURCE_KEY, OLDER_SOURCE);
		CatalogImportPreview newer = imports.preview(SOURCE_KEY, NEWER_SOURCE);
		CatalogApprovalManifest olderApproval = imports.loadApproval(OLDER_APPROVAL);
		CatalogApprovalManifest newerApproval = imports.loadApproval(NEWER_APPROVAL);
		CountDownLatch start = new CountDownLatch(1);
		ExecutorService workers = Executors.newFixedThreadPool(2);
		try {
			Future<CatalogImportResult> olderResult = workers.submit(() -> {
				start.await();
				return imports.importApproved(older.batchId(), olderApproval);
			});
			Future<CatalogImportResult> newerResult = workers.submit(() -> {
				start.await();
				return imports.importApproved(newer.batchId(), newerApproval);
			});
			start.countDown();
			assertThat(olderResult.get(20, TimeUnit.SECONDS).status()).isEqualTo("IMPORTED");
			assertThat(newerResult.get(20, TimeUnit.SECONDS).updatedCount()).isEqualTo(1);
		} finally {
			workers.shutdownNow();
			assertThat(workers.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
		}

		assertNewerSourceState(newer);
		assertThat(jdbc.queryForObject("select count(*) from product_variant where sku='IMP-ATLAS-32-1TB'",
				Integer.class)).isEqualTo(1);
	}

	@Test
	void sendsCategoryChangesToReviewAndRechecksCategoryAtImportTime() {
		importBaseFeed();
		CatalogImportPreview categoryChange = imports.preview(SOURCE_KEY, CATEGORY_SOURCE);
		assertThat(categoryChange.reviewCount()).isEqualTo(1);
		assertThat(categoryChange.items().getFirst().action()).isEqualTo("REVIEW");
		assertThat(categoryChange.items().getFirst().reviewReason()).contains("CATEGORY_CHANGE");

		CatalogImportPreview stalePreview = imports.preview(SOURCE_KEY, OLDER_SOURCE);
		assertThat(stalePreview.updateCount()).isEqualTo(1);
		Long productId = jdbc.queryForObject("select product_id from product_variant where sku='IMP-ATLAS-32-1TB'",
				Long.class);
		jdbc.update("delete from computer where product_id=?", productId);
		jdbc.update("insert into peripheral(product_id,peripheral_type,connection_types) values (?,'Reclassified','[]')",
				productId);
		jdbc.update("update product set category='Peripheral' where product_id=?", productId);

		CatalogImportResult result = imports.importApproved(stalePreview.batchId(), imports.loadApproval(OLDER_APPROVAL));

		assertThat(result.updatedCount()).isZero();
		assertThat(result.reviewCount()).isEqualTo(1);
		assertThat(jdbc.queryForObject("select category from product where product_id=?", String.class, productId))
				.isEqualTo("Peripheral");
		assertThat(jdbc.queryForObject("select count(*) from peripheral where product_id=?", Integer.class, productId))
				.isEqualTo(1);
		assertThat(jdbc.queryForObject("select count(*) from computer where product_id=?", Integer.class, productId))
				.isZero();
		assertThat(jdbc.queryForObject("select count(*) from product_variant where product_id=?", Integer.class, productId))
				.isEqualTo(2);
		assertThat(jdbc.queryForObject("select variant_name from product_variant where sku='IMP-ATLAS-32-1TB'",
				String.class)).isEqualTo("32 GB / 1 TB");
		assertThat(jdbc.queryForObject("""
				select spec_value from technical_spec ts join product_variant v on v.variant_id=ts.variant_id
				where v.sku='IMP-ATLAS-32-1TB' and ts.source=? and ts.spec_key='CPU'
				""", String.class, SOURCE_KEY)).isEqualTo("Intel Core Ultra 7");
	}

	@Test
	void importsOnlyQualityEligibleTechApiVariantsAndPreservesReviewedSourceRecords() throws Exception {
		CatalogImportPreview preview = imports.preview(TECHAPI_SOURCE_KEY, TECHAPI_SOURCE);

		assertThat(preview.addCount()).isEqualTo(198);
		assertThat(preview.updateCount()).isZero();
		assertThat(preview.skipCount()).isZero();
		assertThat(preview.reviewCount()).isEqualTo(202);
		assertThat(preview.items()).filteredOn(item -> "Computer".equals(item.normalized().category())).hasSize(100);
		assertThat(preview.items()).filteredOn(item -> "Smartphone".equals(item.normalized().category())).hasSize(100);
		assertThat(preview.items()).filteredOn(item -> "Peripheral".equals(item.normalized().category())).hasSize(100);
		assertThat(preview.items()).filteredOn(item -> "MobileAccessory".equals(item.normalized().category())).isEmpty();
		CatalogImportPreview.PreviewItem chromebook = preview.items().stream()
				.filter(item -> "techapi-laptop-228fb7ab0740ed8f29b5".equals(item.sourceItemKey()))
				.findFirst().orElseThrow();
		assertThat(chromebook.normalized().category()).isEqualTo("Computer");
		assertThat(chromebook.normalized().specifications())
				.anySatisfy(spec -> {
					assertThat(spec.key()).isEqualTo("DATA_LICENSE");
					assertThat(spec.value()).isEqualTo("CC-BY-SA-4.0");
				});

		CatalogApprovalManifest approval = imports.loadApproval(TECHAPI_APPROVAL);
		CatalogImportResult imported = imports.importApproved(preview.batchId(), approval);
		CatalogImportResult replay = imports.importApproved(preview.batchId(), approval);

		assertThat(imported.addedCount()).isEqualTo(198);
		assertThat(imported.reviewCount()).isEqualTo(202);
		assertThat(replay.batchId()).isEqualTo(preview.batchId());
		assertThat(replay.replay()).isTrue();
		assertThat(jdbc.queryForObject("select count(*) from product_variant where sku like 'TZ-TA-%'",
				Integer.class)).isEqualTo(198);
		assertThat(jdbc.queryForObject("select count(distinct sku) from product_variant where sku like 'TZ-TA-%'",
				Integer.class)).isEqualTo(198);
		assertThat(jdbc.queryForObject("""
				select count(*) from computer c join product_variant v on v.product_id=c.product_id
				where v.sku like 'TZ-TA-CMP-%'
				""", Integer.class)).isEqualTo(92);
		assertThat(jdbc.queryForObject("""
				select count(*) from smartphone s join product_variant v on v.product_id=s.product_id
				where v.sku like 'TZ-TA-PHO-%'
				""", Integer.class)).isEqualTo(8);
		assertThat(jdbc.queryForObject("""
				select count(*) from peripheral p join product_variant v on v.product_id=p.product_id
				where v.sku like 'TZ-TA-PER-%'
				""", Integer.class)).isEqualTo(98);
		assertThat(jdbc.queryForObject("""
				select count(*) from mobile_accessory m join product_variant v on v.product_id=m.product_id
				where v.sku like 'TZ-TA-ACC-%'
				""", Integer.class)).isZero();
		assertThat(jdbc.queryForObject("""
				select count(*) from inventory_balance where variant_id in
				(select variant_id from product_variant where sku like 'TZ-TA-%')
				""", Integer.class)).isZero();
		assertThat(jdbc.queryForObject("""
				select count(*) from compatibility_rule where primary_variant_id in
				(select variant_id from product_variant where sku like 'TZ-TA-%')
				or accessory_variant_id in
				(select variant_id from product_variant where sku like 'TZ-TA-%')
				""", Integer.class)).isZero();
		assertThat(jdbc.queryForObject("""
				select count(*) from catalog_variant_provenance where source_key=? and collected_at=?
				""", Integer.class, TECHAPI_SOURCE_KEY, Timestamp.from(preview.collectedAt()))).isEqualTo(198);
		assertThat(search.execute(SearchRequest.forCatalog(
				"Acer Chromebook 14", Map.of(), "name_asc", 0, 10)))
				.extracting(ProductVariant::getSku)
				.contains("TZ-TA-CMP-228FB7AB07");
		assertThat(preview.items()).filteredOn(item -> item.normalized().category()==null).hasSize(100);
		assertThat(preview.items()).filteredOn(item -> item.reviewReason()!=null && item.reviewReason().contains("CONDITION_POLICY_REVIEW")).hasSize(2);
		assertThat(jdbc.queryForObject("select count(*) from technical_spec where source=? and verified_at is not null",Integer.class,TECHAPI_SOURCE_KEY)).isZero();
		var output=java.nio.file.Files.createTempDirectory(java.nio.file.Path.of("target"),"techapi-quality-index-");
		var adapter=new FileCatalogIndexAdapter(importRepository,objectMapper,output.toString());
		assertThat(adapter.rebuild("TEXT").documentCount()).isEqualTo(204); // 198 TechAPI + six business fixture SKUs.
		int exportedTechApi=0;
		for(String line:java.nio.file.Files.readAllLines(output.resolve("text-index.jsonl"))) {
			var doc=objectMapper.readTree(line);
			if (!TECHAPI_SOURCE_KEY.equals(doc.at("/dataSources/0/sourceKey").asText())) continue;
			exportedTechApi++;
			assertThat(doc.at("/dataSources/0/sourceContentHash").asText()).isEqualTo(preview.contentHash());
			assertThat(doc.at("/dataSources/0/metadata/license").asText()).isEqualTo("CC-BY-SA-4.0");
			assertThat(doc.at("/dataSources/0/metadata/changes").asText()).contains("normalized by TechZone");
			assertThat(doc.at("/dataSources/0/metadata/revision").asText()).hasSize(40);
			assertThat(doc.at("/dataSources/0/metadata/sourceUrls").asText()).isNotBlank();
			doc.get("technicalSpecifications").forEach(spec -> assertThat(spec.get("verified").asBoolean()).isFalse());
		}
		assertThat(exportedTechApi).isEqualTo(198);
		var imageRefresh=new CatalogIndexRefreshService(importRepository,adapter).refresh("IMAGE").getFirst();
		assertThat(imageRefresh.documentCount()).isZero(); assertThat(imageRefresh.note()).contains("NO_APPROVED_LICENSED_RASTER");
		assertThat(jdbc.queryForObject("select result_note from catalog_index_refresh where refresh_id=?",String.class,imageRefresh.refreshId())).isEqualTo(imageRefresh.note());

	}

	@Test
	void recordsChangedFeedFormatAndRecordsFailedIndexBeforeRetryingFromCatalog() {
		assertThatThrownBy(() -> imports.preview(SOURCE_KEY,
				"classpath:catalog-import/changed-feed.json"))
				.isInstanceOf(CatalogSourceFormatException.class)
				.hasMessageContaining("schemaVersion");
		assertThat(jdbc.queryForObject("""
				select count(*) from catalog_import_batch where source_key=? and batch_status='FAILED'
				""", Integer.class, SOURCE_KEY)).isEqualTo(1);

		indexAdapter.fail.set(true);
		CatalogIndexRefreshResult failed = indexes.refresh("TEXT").getFirst();
		assertThat(failed.status()).isEqualTo("FAILED");
		assertThat(jdbc.queryForObject("select refresh_status from catalog_index_refresh where refresh_id=?",
				String.class, failed.refreshId())).isEqualTo("FAILED");

		indexAdapter.fail.set(false);
		CatalogIndexRefreshResult retried = indexes.refresh("TEXT").getFirst();
		assertThat(retried.status()).isEqualTo("SUCCEEDED");
		assertThat(retried.documentCount()).isEqualTo(42);
		assertThat(jdbc.queryForObject("select count(*) from catalog_index_refresh where index_kind='TEXT'",
				Integer.class)).isEqualTo(2);
	}

	private void clean() {
		jdbc.update("delete from compatibility_rule where primary_variant_id in (select variant_id from catalog_variant_provenance where source_key in (?,?)) or accessory_variant_id in (select variant_id from catalog_variant_provenance where source_key in (?,?))", SOURCE_KEY, TECHAPI_SOURCE_KEY, SOURCE_KEY, TECHAPI_SOURCE_KEY);
		jdbc.update("delete from inventory_balance where variant_id in (select variant_id from catalog_variant_provenance where source_key in (?,?))", SOURCE_KEY, TECHAPI_SOURCE_KEY);
		jdbc.update("delete from cart_item where variant_id in (select variant_id from catalog_variant_provenance where source_key in (?,?))", SOURCE_KEY, TECHAPI_SOURCE_KEY);
		jdbc.update("delete from technical_spec_verification where technical_spec_id in (select technical_spec_id from technical_spec where source in (?,?))", SOURCE_KEY, TECHAPI_SOURCE_KEY);
		jdbc.update("delete from catalog_verified_at_correction where expected_source in (?,?)", SOURCE_KEY, TECHAPI_SOURCE_KEY);
		jdbc.update("delete from catalog_commercial_decision where variant_id in (select variant_id from catalog_variant_provenance where source_key in (?,?))", SOURCE_KEY, TECHAPI_SOURCE_KEY);
		jdbc.update("delete from catalog_index_refresh");
		jdbc.update("delete from catalog_image where source_key in (?,?)", SOURCE_KEY, TECHAPI_SOURCE_KEY);
		jdbc.update("delete from technical_spec where source in (?,?)", SOURCE_KEY, TECHAPI_SOURCE_KEY);
		jdbc.update("delete from catalog_variant_provenance where source_key in (?,?)", SOURCE_KEY, TECHAPI_SOURCE_KEY);
		jdbc.update("""
				delete from catalog_import_item where batch_id in
				(select batch_id from catalog_import_batch where source_key in (?,?))
				""", SOURCE_KEY, TECHAPI_SOURCE_KEY);
		jdbc.update("delete from catalog_import_batch where source_key in (?,?)", SOURCE_KEY, TECHAPI_SOURCE_KEY);
		jdbc.update("delete from product_variant where sku like 'IMP-ATLAS-%' or sku like 'TZ-TA-%'");
		jdbc.update("""
				delete from peripheral where product_id in (select product_id from product
				where product_name='TechZone Atlas Import 14' or description like 'Data from TechAPI:%')
				""");
		jdbc.update("""
				delete from computer where product_id in (select product_id from product
				where product_name='TechZone Atlas Import 14' or description like 'Data from TechAPI:%')
				""");
		jdbc.update("""
				delete from smartphone where product_id in (select product_id from product
				where description like 'Data from TechAPI:%')
				""");
		jdbc.update("""
				delete from mobile_accessory where product_id in (select product_id from product
				where description like 'Data from TechAPI:%')
				""");
		jdbc.update("""
				delete from product where product_name='TechZone Atlas Import 14'
				or description like 'Data from TechAPI:%'
				""");
	}

	private CatalogImportPreview importBaseFeed() {
		CatalogImportPreview preview = imports.preview(SOURCE_KEY, SOURCE);
		CatalogImportResult result = imports.importApproved(preview.batchId(), imports.loadApproval(APPROVAL));
		assertThat(result.addedCount()).isEqualTo(2);
		return preview;
	}

	private void assertNewerSourceState(CatalogImportPreview newer) {
		CatalogImportPreview.PreviewItem expected = newer.items().getFirst();
		assertThat(jdbc.queryForObject("select variant_name from product_variant where sku='IMP-ATLAS-32-1TB'",
				String.class)).isEqualTo("32 GB / 1 TB newer batch");
		assertThat(jdbc.queryForObject("""
				select spec_value from technical_spec ts join product_variant v on v.variant_id=ts.variant_id
				where v.sku='IMP-ATLAS-32-1TB' and ts.source=? and ts.spec_key='CPU'
				""", String.class, SOURCE_KEY)).isEqualTo("Intel Core Ultra 7 newer batch");
		assertThat(jdbc.queryForList("""
				select image_url from catalog_image ci join product_variant v on v.variant_id=ci.variant_id
				where v.sku='IMP-ATLAS-32-1TB' and ci.source_key=? order by image_url
				""", String.class, SOURCE_KEY)).containsExactly("/catalog/import/atlas-14-side.svg");
		Map<String, Object> provenance = jdbc.queryForMap("""
				select collected_at,record_hash,last_batch_id from catalog_variant_provenance cp
				join product_variant v on v.variant_id=cp.variant_id
				where v.sku='IMP-ATLAS-32-1TB' and cp.source_key=?
				""", SOURCE_KEY);
		assertThat(((Timestamp) provenance.get("collected_at")).toInstant()).isEqualTo(Instant.parse("2026-11-25T09:00:00Z"));
		assertThat(provenance.get("record_hash")).isEqualTo(expected.normalized().recordHash());
		assertThat(((Number) provenance.get("last_batch_id")).longValue()).isEqualTo(newer.batchId());
		assertThat(jdbc.queryForObject("select price from product_variant where sku='IMP-ATLAS-32-1TB'",
				java.math.BigDecimal.class)).isEqualByComparingTo("27990000.00");
		assertThat(jdbc.queryForObject("""
				select count(*) from inventory_balance where variant_id in
				(select variant_id from product_variant where sku like 'IMP-ATLAS-%')
				""", Integer.class)).isZero();
		assertThat(jdbc.queryForObject("""
				select count(*) from compatibility_rule where primary_variant_id in
				(select variant_id from product_variant where sku like 'IMP-ATLAS-%')
				or accessory_variant_id in (select variant_id from product_variant where sku like 'IMP-ATLAS-%')
				""", Integer.class)).isZero();
	}

	@TestConfiguration
	static class IndexTestConfiguration {
		@Bean
		@Primary
		ToggleIndexAdapter toggleIndexAdapter() {
			return new ToggleIndexAdapter();
		}
	}

	static class ToggleIndexAdapter implements CatalogIndexAdapter {
		private final AtomicBoolean fail = new AtomicBoolean();

		@Override
		public IndexBuildResult rebuild(String indexKind) {
			if (fail.get()) throw new IllegalStateException("synthetic index failure");
			return new IndexBuildResult(42, "d".repeat(64));
		}
	}
}
