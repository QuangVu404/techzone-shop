package techzone.infrastructure;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import techzone.application.service.CatalogApprovalManifest;
import techzone.application.service.CatalogImportItem;
import techzone.application.service.CatalogImportPreview;
import techzone.application.service.CatalogImportResult;
import techzone.application.service.CatalogIndexRefreshResult;

@Repository
public class CatalogImportRepository {
	private final TechZoneDatabase database;
	private final JdbcTemplate jdbc;
	private final ObjectMapper objectMapper;
	private final CatalogApprovalPolicy approvalPolicy;

	public CatalogImportRepository(TechZoneDatabase database, ObjectMapper objectMapper, CatalogApprovalPolicy approvalPolicy) {
		this.database = database;
		this.jdbc = new JdbcTemplate(database.dataSource());
		this.objectMapper = objectMapper;
		this.approvalPolicy = approvalPolicy;
	}

	public Optional<CatalogImportPreview> findPreview(String sourceKey, String contentHash) {
		List<Long> ids = jdbc.query("select batch_id from catalog_import_batch where source_key=? and content_hash=? and normalization_version=?",
				(rs, row) -> rs.getLong(1), sourceKey, contentHash, techzone.application.service.CatalogImportNormalizer.VERSION);
		return ids.isEmpty() ? Optional.empty() : Optional.of(loadPreview(ids.getFirst()));
	}

	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public void saveFailedBatch(String sourceKey, String sourceLocation, String contentHash,
			String errorMessage) {
		if (!jdbc.queryForList("select batch_id from catalog_import_batch where source_key=? and content_hash=? and normalization_version=?",
				Long.class, sourceKey, contentHash, techzone.application.service.CatalogImportNormalizer.VERSION).isEmpty()) {
			return;
		}
		String message = errorMessage == null ? "Source parsing failed" : errorMessage;
		if (message.length() > 2000) message = message.substring(0, 2000);
		jdbc.update("""
				insert into catalog_import_batch(batch_id,source_key,source_location,content_hash,
				 collected_at,previewed_at,batch_status,item_count,add_count,update_count,skip_count,review_count,error_message,normalization_version)
				values (?,?,?,?,?,?,'FAILED',0,0,0,0,0,?,?) on conflict (source_key,content_hash,normalization_version) do nothing
				""", database.nextId(), sourceKey, sourceLocation, contentHash,
				UtcJdbc.timestamp(Instant.now()), UtcJdbc.timestamp(Instant.now()), message, techzone.application.service.CatalogImportNormalizer.VERSION);
	}

	@Transactional
	public CatalogImportPreview savePreview(String sourceKey, String sourceLocation, String contentHash,
			Instant collectedAt, List<PreparedItem> items) {
		jdbc.query("select pg_advisory_xact_lock(hashtextextended(?,0))", rs -> { rs.next(); return null; },
				"PREVIEW:" + sourceKey + ":" + contentHash + ":" + techzone.application.service.CatalogImportNormalizer.VERSION);
		Optional<CatalogImportPreview> existing = findPreview(sourceKey, contentHash);
		if (existing.isPresent()) {
			return existing.get();
		}
		long batchId = database.nextId();
		int add = count(items, "ADD");
		int update = count(items, "UPDATE");
		int skip = count(items, "SKIP");
		int review = count(items, "REVIEW");
		jdbc.update("""
				insert into catalog_import_batch(batch_id,source_key,source_location,content_hash,
				 collected_at,previewed_at,batch_status,item_count,add_count,update_count,skip_count,review_count,normalization_version)
				values (?,?,?,?,?,?,'PREVIEWED',?,?,?,?,?,?)
				""", batchId, sourceKey, sourceLocation, contentHash, UtcJdbc.timestamp(collectedAt),
				UtcJdbc.timestamp(Instant.now()), items.size(), add, update, skip, review, techzone.application.service.CatalogImportNormalizer.VERSION);
		for (PreparedItem item : items) {
			jdbc.update("""
					insert into catalog_import_item(item_id,batch_id,source_item_key,identity_key,
					 proposed_action,review_reason,approval_status,normalized_payload,record_hash)
					values (?,?,?,?,?,?,'PENDING',?,?)
					""", database.nextId(), batchId, item.item().sourceItemKey(), item.item().identityKey(),
					item.action(), item.reviewReason(), json(item.item()), item.item().recordHash());
		}
		return loadPreview(batchId);
	}

	public CatalogImportPreview loadPreview(long batchId) {
		BatchState batch = jdbc.queryForObject("""
				select batch_id,source_key,source_location,content_hash,collected_at,batch_status,
				       add_count,update_count,skip_count,review_count,imported_at,normalization_version
				from catalog_import_batch where batch_id=?
				""", this::mapBatch, batchId);
		if (batch == null) {
			throw new IllegalArgumentException("Unknown catalog import batch: " + batchId);
		}
		return new CatalogImportPreview(batch.batchId(), batch.sourceKey(), batch.sourceLocation(),
				batch.contentHash(), batch.collectedAt(), batch.status(), batch.addCount(), batch.updateCount(),
				batch.skipCount(), batch.reviewCount(), loadItems(batchId));
	}

	public SourceMatch findSourceMatch(String sourceKey, String sourceItemKey) {
		if (sourceItemKey == null) {
			return null;
		}
		List<SourceMatch> matches = jdbc.query("""
				select cp.variant_id,cp.record_hash,cp.collected_at,v.sku,v.product_id,p.category,
				(select product_key from catalog_product_identity pi where pi.source_key=cp.source_key and pi.product_id=v.product_id) as product_key
				from catalog_variant_provenance cp
				join product_variant v on v.variant_id=cp.variant_id
				join product p on p.product_id=v.product_id
				where cp.source_key=? and cp.source_item_key=?
				""", this::mapSourceMatch, sourceKey, sourceItemKey);
		return matches.isEmpty() ? null : matches.getFirst();
	}

	private SourceMatch lockSourceMatch(String sourceKey, String sourceItemKey) {
		jdbc.query("select pg_advisory_xact_lock(hashtextextended(?,0))", resultSet -> {
			resultSet.next();
			return null;
		}, sourceKey + '\u001f' + sourceItemKey);
		List<SourceMatch> matches = jdbc.query("""
				select cp.variant_id,cp.record_hash,cp.collected_at,v.sku,v.product_id,p.category,
				(select product_key from catalog_product_identity pi where pi.source_key=cp.source_key and pi.product_id=v.product_id) as product_key
				from catalog_variant_provenance cp
				join product_variant v on v.variant_id=cp.variant_id
				join product p on p.product_id=v.product_id
				where cp.source_key=? and cp.source_item_key=?
				for update of cp,v,p
				""", this::mapSourceMatch, sourceKey, sourceItemKey);
		return matches.isEmpty() ? null : matches.getFirst();
	}

	public Long findVariantIdBySku(String sku) {
		if (sku == null) {
			return null;
		}
		List<Long> ids = jdbc.query("select variant_id from product_variant where upper(sku)=upper(?)",
				(rs, row) -> rs.getLong(1), sku);
		return ids.isEmpty() ? null : ids.getFirst();
	}

	public boolean hasConflictingSpec(long variantId, String sourceKey,
			List<CatalogImportItem.Specification> specifications) {
		for (CatalogImportItem.Specification specification : specifications) {
			Integer conflicts = jdbc.queryForObject("""
					select count(*) from technical_spec
					where variant_id=? and upper(spec_key)=upper(?) and (coalesce(source,'')<>? or verified_at is not null)
					  and (lower(spec_value)<>lower(?) or coalesce(upper(unit),'')<>coalesce(upper(?),''))
					""", Integer.class, variantId, specification.key(), sourceKey,
					specification.value(), specification.unit());
			if (conflicts != null && conflicts > 0) {
				return true;
			}
		}
		return false;
	}

	@Transactional
	public BatchState lockBatch(long batchId) {
		BatchState state = jdbc.queryForObject("""
				select batch_id,source_key,source_location,content_hash,collected_at,batch_status,
				       add_count,update_count,skip_count,review_count,imported_at,normalization_version
				from catalog_import_batch where batch_id=? for update
				""", this::mapBatch, batchId);
		if (state == null) {
			throw new IllegalArgumentException("Unknown catalog import batch: " + batchId);
		}
		return state;
	}

	public List<CatalogImportPreview.PreviewItem> loadItems(long batchId) {
		return jdbc.query("""
				select item_id,source_item_key,identity_key,proposed_action,review_reason,
				       approval_status,imported_variant_id,normalized_payload
				from catalog_import_item where batch_id=? order by item_id
				""", (rs, row) -> new CatalogImportPreview.PreviewItem(rs.getLong("item_id"),
				rs.getString("source_item_key"), rs.getString("identity_key"),
				rs.getString("proposed_action"), rs.getString("review_reason"),
				rs.getString("approval_status"), nullableLong(rs, "imported_variant_id"),
				fromJson(rs.getString("normalized_payload"))), batchId);
	}

	public ApplyItemResult applyItem(long batchId, String sourceKey, CatalogImportPreview.PreviewItem staged,
			CatalogApprovalManifest.Approval approval) {
		CatalogImportItem item = staged.normalized();
		SourceMatch sourceMatch = lockSourceMatch(sourceKey, item.sourceItemKey());
		long variantId;
		long productId;
		if (sourceMatch == null) {
			String sku = item.sku() == null ? normalizeAssignedSku(approval.assignedSku()) : item.sku();
			if (findVariantIdBySku(sku) != null) {
				throw new IllegalStateException("Approved SKU now collides with the live catalogue: " + sku);
			}
			productId = findOrCreateProduct(sourceKey, item, approval.active());
			if (productId < 0) return rejectAtImport(staged.itemId(), "PRODUCT_FAMILY_CATEGORY_CHANGED");
			variantId = database.nextId();
			jdbc.update("""
					insert into product_variant(variant_id,sku,variant_name,price,sale_price,warranty_months,product_id)
					values (?,?,?,?,?,?,?)
					""", variantId, sku, item.variantName(), approval.price(), approval.salePrice(),
					approval.warrantyMonths(), productId);
			jdbc.update("""
					insert into catalog_variant_provenance(provenance_id,variant_id,source_key,source_item_key,
					 source_url,collected_at,record_hash,last_batch_id,source_metadata) values (?,?,?,?,?,?,?,?,?)
					""", database.nextId(), variantId, sourceKey, item.sourceItemKey(), item.sourceUrl(),
					UtcJdbc.timestamp(item.collectedAt()), item.recordHash(), batchId, json(item.sourceMetadata()));
		} else {
			if ((item.sku() != null && !sourceMatch.sku().equalsIgnoreCase(item.sku()))
					|| (approval.assignedSku() != null && !sourceMatch.sku().equalsIgnoreCase(approval.assignedSku()))) {
				return rejectAtImport(staged.itemId(), "SOURCE_IDENTITY_CHANGED");
			}
			if (!sourceMatch.category().equals(item.category())) {
				return rejectAtImport(staged.itemId(), "CATEGORY_CHANGED_AFTER_PREVIEW");
			}
			if (!Objects.equals(sourceMatch.productKey(),item.productIdentityKey())) {
				return rejectAtImport(staged.itemId(), "PRODUCT_MODEL_IDENTITY_REVIEW");
			}
			if (sourceMatch.collectedAt().isAfter(item.collectedAt())) {
				return rejectAtImport(staged.itemId(), "STALE_SOURCE_RECORD");
			}
			if (sourceMatch.collectedAt().equals(item.collectedAt())
					&& !sourceMatch.recordHash().equals(item.recordHash())) {
				return rejectAtImport(staged.itemId(), "SOURCE_TIMESTAMP_CONFLICT");
			}
			if (sourceMatch.recordHash().equals(item.recordHash())) {
				return rejectAtImport(staged.itemId(), "ALREADY_CURRENT");
			}
			variantId = sourceMatch.variantId();
			productId = sourceMatch.productId();
			jdbc.queryForList("select technical_spec_id from technical_spec where variant_id=? for update", Long.class, variantId);
			if (hasConflictingSpec(variantId, sourceKey, item.specifications())) {
				return rejectAtImport(staged.itemId(), "LIVE_SPEC_CONFLICT");
			}
			jdbc.update("update product_variant set variant_name=? where variant_id=?", item.variantName(), variantId);
			updateProduct(productId, item);
			jdbc.update("""
					update catalog_variant_provenance set source_url=?,collected_at=?,record_hash=?,last_batch_id=?,source_metadata=?
					where source_key=? and source_item_key=?
					""", item.sourceUrl(), UtcJdbc.timestamp(item.collectedAt()), item.recordHash(), batchId, json(item.sourceMetadata()),
					sourceKey, item.sourceItemKey());
			jdbc.update("delete from technical_spec where variant_id=? and source=? and verified_at is null", variantId, sourceKey);
			jdbc.update("delete from catalog_image where variant_id=? and source_key=?", variantId, sourceKey);
		}
		insertSpecifications(variantId, sourceKey, item);
		insertImages(variantId, sourceKey, item);
		jdbc.update("""
				update catalog_import_item set approval_status='APPROVED',imported_variant_id=? where item_id=?
				""", variantId, staged.itemId());
		return new ApplyItemResult(true, variantId, null);
	}

	public void recordCommercialDecision(long batchId, long variantId, CatalogApprovalManifest manifest,
			CatalogApprovalManifest.Approval approval, boolean replace) {
		String conflict = replace ? "do update set decision=excluded.decision,sellable=excluded.sellable,"
				+ "reviewed_by=excluded.reviewed_by,reviewed_at=excluded.reviewed_at,batch_id=excluded.batch_id,"
				+ "approval_payload=excluded.approval_payload" : "do nothing";
		jdbc.update("""
				insert into catalog_commercial_decision(variant_id,decision,sellable,reviewed_by,reviewed_at,batch_id,approval_payload)
				values (?,?,?,?,?,?,?) on conflict (variant_id)
				""" + conflict, variantId, "SYNTHETIC_TEST".equals(manifest.purpose()) ? "SYNTHETIC_TEST" : "APPROVED",
				Boolean.TRUE.equals(approval.active()), manifest.reviewedBy(),
				manifest.reviewedAt() == null ? null : UtcJdbc.timestamp(manifest.reviewedAt()), batchId, json(approval));
	}

	public void approveCommerce(long batchId, String sourceKey, CatalogImportPreview.PreviewItem staged,
			CatalogApprovalManifest manifest, CatalogApprovalManifest.Approval approval) {
		SourceMatch match = lockSourceMatch(sourceKey, staged.sourceItemKey());
		if (match == null || !match.recordHash().equals(staged.normalized().recordHash())
				|| !match.category().equals(staged.normalized().category())) {
			throw new IllegalStateException("Commercial review no longer matches live source record");
		}
		if (approval.assignedSku() != null && !match.sku().equalsIgnoreCase(approval.assignedSku())) {
			throw new IllegalArgumentException("Commercial review cannot change the live SKU");
		}
		jdbc.update("update product_variant set price=?,sale_price=?,warranty_months=? where variant_id=?",
				approval.price(), approval.salePrice(), approval.warrantyMonths(), match.variantId());
		recordCommercialDecision(batchId, match.variantId(), manifest, approval, true);
	}

	public void verifyTechnicalSpec(long id, String expectedValue, String expectedUnit, String subject, String evidence) {
		Integer reviewers = jdbc.queryForObject("""
				select count(*) from user_account a where a.auth_subject=? and a.account_status='ACTIVE'
				and exists(select 1 from user_account_role r where r.user_id=a.user_id
				and r.role_code in ('TECHNICIAN','STORE_MANAGER'))
				""", Integer.class, subject);
		if (reviewers == null || reviewers != 1) throw new IllegalArgumentException("Technical reviewer must be ACTIVE TECHNICIAN or STORE_MANAGER");
		Long variant = jdbc.queryForObject("select variant_id from technical_spec where technical_spec_id=?", Long.class, id);
		jdbc.queryForObject("select variant_id from product_variant where variant_id=? for update", Long.class, variant);
		Map<String,Object> spec = jdbc.queryForMap("select * from technical_spec where technical_spec_id=? for update", id);
		if (!techzone.domain.catalog.TechnicalSpec.isTechnicalFactKey((String)spec.get("spec_key"))) throw new IllegalArgumentException("Source metadata is not a technical compatibility fact");
		if (!expectedValue.equals(spec.get("spec_value")) || !Objects.equals(expectedUnit, spec.get("unit"))) {
			throw new IllegalStateException("Technical specification changed since review");
		}
		java.time.LocalDateTime now = UtcJdbc.timestamp(Instant.now());
		jdbc.update("update technical_spec set verified_at=? where technical_spec_id=?", now, id);
		jdbc.update("""
				insert into technical_spec_verification(technical_spec_id,spec_key,spec_value,unit,source,verified_at,verified_by,evidence)
				values (?,?,?,?,?,?,?,?) on conflict (technical_spec_id) do update set
				spec_key=excluded.spec_key,spec_value=excluded.spec_value,unit=excluded.unit,source=excluded.source,
				verified_at=excluded.verified_at,verified_by=excluded.verified_by,evidence=excluded.evidence
				""", id, spec.get("spec_key"), expectedValue, expectedUnit, spec.get("source"), now, subject, evidence);
	}

	private ApplyItemResult rejectAtImport(long itemId, String reason) {
		jdbc.update("""
				update catalog_import_item
				set approval_status='NOT_APPROVED',
				    review_reason=case when review_reason is null or review_reason='' then ? else review_reason||';'||? end
				where item_id=?
				""", reason, reason, itemId);
		return new ApplyItemResult(false, null, reason);
	}

	public void markNotApproved(long itemId) {
		jdbc.update("update catalog_import_item set approval_status='NOT_APPROVED' where item_id=?", itemId);
	}

	public CatalogImportResult completeBatch(BatchState batch, int added, int updated,
			int skipped, int review) {
		Instant importedAt = Instant.now();
		jdbc.update("""
				update catalog_import_batch
				set batch_status='IMPORTED',imported_at=?,add_count=?,update_count=?,skip_count=?,review_count=?
				where batch_id=?
				""", UtcJdbc.timestamp(importedAt), added, updated, skipped, review, batch.batchId());
		return new CatalogImportResult(batch.batchId(), batch.sourceKey(), batch.contentHash(), "IMPORTED",
				added, updated, skipped, review, importedAt, false);
	}

	public CatalogImportResult importedResult(BatchState batch, boolean replay) {
		return new CatalogImportResult(batch.batchId(), batch.sourceKey(), batch.contentHash(), batch.status(),
				batch.addCount(), batch.updateCount(), batch.skipCount(), batch.reviewCount(),
				batch.importedAt(), replay);
	}

	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public long startIndexRefresh(String kind, Instant requestedAt) {
		long id = database.nextId();
		jdbc.update("insert into catalog_index_refresh(refresh_id,index_kind,refresh_status,requested_at) values (?,?,'RUNNING',?)",
				id, kind, UtcJdbc.timestamp(requestedAt));
		return id;
	}

	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public CatalogIndexRefreshResult finishIndexRefresh(long id, String kind, Instant requestedAt,
			int documentCount, String contentHash, String note) {
		Instant completedAt = Instant.now();
		jdbc.update("""
				update catalog_index_refresh set refresh_status='SUCCEEDED',completed_at=?,document_count=?,content_hash=?,error_message=null,result_note=?
				where refresh_id=?
				""", UtcJdbc.timestamp(completedAt), documentCount, contentHash, note, id);
		return new CatalogIndexRefreshResult(id, kind, "SUCCEEDED", documentCount, contentHash,
				requestedAt, completedAt, null, note);
	}

	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public CatalogIndexRefreshResult failIndexRefresh(long id, String kind, Instant requestedAt, Exception failure) {
		Instant completedAt = Instant.now();
		String message = failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage();
		if (message.length() > 2000) message = message.substring(0, 2000);
		jdbc.update("""
				update catalog_index_refresh set refresh_status='FAILED',completed_at=?,error_message=? where refresh_id=?
				""", UtcJdbc.timestamp(completedAt), message, id);
		return new CatalogIndexRefreshResult(id, kind, "FAILED", 0, null, requestedAt, completedAt, message);
	}

	private static final String SOURCE_EXPORT_SQL = """
		(select coalesce(jsonb_agg(jsonb_build_object('sourceKey',cp.source_key,'sourceItemKey',cp.source_item_key,
		 'sourceUrl',cp.source_url,'collectedAt',cp.collected_at at time zone 'UTC','recordHash',cp.record_hash,
		 'sourceContentHash',batch.content_hash,'normalizationVersion',batch.normalization_version,
		 'metadata',cp.source_metadata::jsonb) order by cp.source_key),'[]'::jsonb)::text
		 from catalog_variant_provenance cp join catalog_import_batch batch on batch.batch_id=cp.last_batch_id
		 where cp.variant_id=v.variant_id)
		""";

	public List<IndexDocument> loadTextIndexDocuments() {
		String sql="""
			select v.variant_id,v.sku,p.product_id,p.product_name,p.brand_name,p.category,
			(select coalesce(jsonb_agg(jsonb_build_object('key',s.spec_key,'value',s.spec_value,'unit',s.unit,
			 'source',s.source,'verified',s.verified_at is not null and
			""" + CatalogRepository.verificationAttestationSql() + """
			 ) order by upper(btrim(s.spec_key)),s.technical_spec_id),'[]'::jsonb)::text from technical_spec s where s.variant_id=v.variant_id
			 ) as technical_specs,
			"""+SOURCE_EXPORT_SQL+"""
			 as data_sources from product_variant v join product p using(product_id) where p.is_active and
			"""+approvalPolicy.eligibilitySql("v")+" order by v.variant_id";
		return jdbc.query(sql,(rs,row) -> {
			var specifications=objectList(rs.getString("technical_specs")).stream()
					.filter(spec -> techzone.domain.catalog.TechnicalSpec.isTechnicalFactKey((String)spec.get("key")))
					.map(spec -> {
						Map<String,Object> result=new LinkedHashMap<>(spec);
						result.put("verified",Boolean.TRUE.equals(spec.get("verified")) &&
								techzone.domain.catalog.TechnicalSpec.hasTechnicalContent((String)spec.get("key"),(String)spec.get("value"),(String)spec.get("source")));
						return result;
					}).toList();
			String text=specifications.stream().map(spec -> spec.get("key")+" "+spec.get("value")+" "+Objects.toString(spec.get("unit"),""))
					.collect(java.util.stream.Collectors.joining(" | "));
			return new IndexDocument(rs.getLong("variant_id"),rs.getString("sku"),rs.getString("product_name"),rs.getString("brand_name"),
					rs.getString("category"),null,text,null,rs.getLong("product_id"),specifications,objectList(rs.getString("data_sources")));
		});
	}

	public List<ImageIndexDocument> loadImageIndexDocuments() {
		String sql="""
			select v.variant_id,v.sku,p.product_id,p.product_name,p.brand_name,p.category,
			jsonb_agg(distinct jsonb_build_object('assetId',a.asset_id,'imageUrl',a.image_url,'contentSha256',a.content_sha256,
			 'mediaType',a.media_type,'width',a.width,'height',a.height,'scope',case when binding.product_id is null then 'VARIANT' else 'PRODUCT' end,
			 'configurationEvidence',false,'sourceKey',a.source_key,'sourceItemKey',a.source_item_key,'sourceUrl',a.source_url,
			 'collectedAt',a.collected_at at time zone 'UTC','license',a.license_code,'licenseUrl',a.license_url,'attribution',a.attribution,
			 'rightsEvidence',a.rights_evidence,'reviewedBy',a.reviewed_by,'reviewedAt',a.reviewed_at at time zone 'UTC',
			 'manifestHash',a.manifest_hash,'bindingManifestHash',binding.manifest_hash))::text as images,
			"""+SOURCE_EXPORT_SQL+"""
			 as data_sources from product_variant v join product p using(product_id)
			 join catalog_image_binding binding on binding.variant_id=v.variant_id or binding.product_id=p.product_id
			 join catalog_image_asset a on a.asset_id=binding.asset_id
			 where p.is_active and
			"""+approvalPolicy.eligibilitySql("v")+" and (a.purpose='PRODUCTION' or (a.purpose='SYNTHETIC_TEST' and "
			+approvalPolicy.syntheticDataAllowedSql()+")) group by v.variant_id,v.sku,p.product_id,p.product_name,p.brand_name,p.category order by v.variant_id";
		return jdbc.query(sql,(rs,row) -> new ImageIndexDocument(rs.getLong("variant_id"),rs.getLong("product_id"),rs.getString("sku"),
				rs.getString("product_name"),rs.getString("brand_name"),rs.getString("category"),objectList(rs.getString("images")),objectList(rs.getString("data_sources"))));
	}

	private List<Map<String,Object>> objectList(String value) {
		try { return objectMapper.readValue(value,new com.fasterxml.jackson.core.type.TypeReference<List<Map<String,Object>>>() {}); }
		catch (JsonProcessingException exception) { throw new IllegalStateException("Invalid index provenance JSON",exception); }
	}

	private long findOrCreateProduct(String sourceKey, CatalogImportItem item, Boolean active) {
		jdbc.query("select pg_advisory_xact_lock(hashtextextended(?,0))", rs -> { rs.next(); return null; },
				"PRODUCT:"+sourceKey+":"+item.productIdentityKey());
		var products = jdbc.queryForList("""
				select p.product_id,p.category from catalog_product_identity pi join product p using(product_id)
				where pi.source_key=? and pi.product_key=? for update of p
				""", sourceKey, item.productIdentityKey());
		if (!products.isEmpty()) {
			var product = products.getFirst();
			return item.category().equals(product.get("category")) ? ((Number)product.get("product_id")).longValue() : -1;
		}
		long productId = database.nextId();
		jdbc.update("""
				insert into product(product_id,product_name,brand_name,category,description,image_url,is_active)
				values (?,?,?,?,?,?,?)
				""", productId, item.productName(), item.brand(), item.category(), item.description(),
				item.imageUrls().isEmpty() ? null : item.imageUrls().getFirst(), Boolean.TRUE.equals(active));
		insertSubtype(productId, item);
		jdbc.update("insert into catalog_product_identity(source_key,product_key,product_id) values (?,?,?)",sourceKey,item.productIdentityKey(),productId);
		return productId;
	}

	private void updateProduct(long productId, CatalogImportItem item) {
		jdbc.update("""
				update product set product_name=case when (select count(*) from product_variant v where v.product_id=product.product_id)>1 then product_name else ? end,brand_name=?,description=?,image_url=coalesce(?,image_url)
				where product_id=?
				""", item.productName(), item.brand(), item.description(),
				item.imageUrls().isEmpty() ? null : item.imageUrls().getFirst(), productId);
		upsertSubtype(productId, item);
	}

	private void insertSubtype(long productId, CatalogImportItem item) {
		upsertSubtype(productId, item);
	}

	private void upsertSubtype(long productId, CatalogImportItem item) {
		String category = item.category();
		Map<String, String> meta = item.sourceMetadata() == null ? Map.of() : item.sourceMetadata();
		switch (category) {
			case "Computer" -> {
				String computerType = meta.getOrDefault("computerType",
						"laptop".equals(meta.get("sourceCategory")) ? "Laptop" : "Computer");
				String formFactor = meta.get("formFactor");
				boolean workstation = Boolean.parseBoolean(meta.getOrDefault("workstation", "false"));
				jdbc.update("""
						insert into computer(product_id,computer_type,form_factor,is_workstation)
						values (?,?,?,?)
						on conflict (product_id) do update set
						 computer_type=coalesce(excluded.computer_type,computer.computer_type),
						 form_factor=coalesce(excluded.form_factor,computer.form_factor),
						 is_workstation=excluded.is_workstation
						""", productId, computerType, formFactor, workstation);
			}
			case "Smartphone" -> jdbc.update("""
					insert into smartphone(product_id,operating_system_family,form_factor,biometric_methods,ip_rating)
					values (?,?,?,cast(? as jsonb),?)
					on conflict (product_id) do update set
					 operating_system_family=coalesce(excluded.operating_system_family,smartphone.operating_system_family),
					 form_factor=coalesce(excluded.form_factor,smartphone.form_factor),
					 biometric_methods=coalesce(excluded.biometric_methods,smartphone.biometric_methods),
					 ip_rating=coalesce(excluded.ip_rating,smartphone.ip_rating)
					""", productId, meta.get("operatingSystemFamily"), meta.get("formFactor"),
					jsonArrayOrNull(meta.get("biometricMethods")), meta.get("ipRating"));
			case "Peripheral" -> {
				String peripheralType = meta.getOrDefault("peripheralType",
						"monitor".equals(meta.get("sourceCategory")) ? "Monitor" : null);
				jdbc.update("""
						insert into peripheral(product_id,peripheral_type,connection_types)
						values (?,?,cast(? as jsonb))
						on conflict (product_id) do update set
						 peripheral_type=coalesce(excluded.peripheral_type,peripheral.peripheral_type),
						 connection_types=coalesce(excluded.connection_types,peripheral.connection_types)
						""", productId, peripheralType, jsonArrayOrNull(meta.get("connectionTypes")));
			}
			case "MobileAccessory" -> jdbc.update("""
					insert into mobile_accessory(product_id,accessory_type,materials)
					values (?,?,cast(? as jsonb))
					on conflict (product_id) do update set
					 accessory_type=coalesce(excluded.accessory_type,mobile_accessory.accessory_type),
					 materials=coalesce(excluded.materials,mobile_accessory.materials)
					""", productId, meta.get("accessoryType"), jsonArrayOrNull(meta.get("materials")));
			default -> throw new IllegalArgumentException("Unsupported normalized category: " + category);
		}
	}

	private String jsonArrayOrNull(String raw) {
		if (raw == null || raw.isBlank()) return null;
		try {
			var parsed = objectMapper.readTree(raw);
			return parsed.isArray() ? objectMapper.writeValueAsString(parsed) : null;
		} catch (JsonProcessingException ignored) {
			return null;
		}
	}

	private void insertSpecifications(long variantId, String sourceKey, CatalogImportItem item) {
		var retainedKeys = new java.util.HashSet<>(jdbc.queryForList("""
				select upper(spec_key) from technical_spec where variant_id=? and source=? and verified_at is not null
				""", String.class, variantId, sourceKey));
		for (CatalogImportItem.Specification spec : item.specifications()) {
			if (retainedKeys.contains(spec.key().toUpperCase(java.util.Locale.ROOT))) continue;
			jdbc.update("""
					insert into technical_spec(technical_spec_id,spec_key,spec_value,unit,source,verified_at,variant_id)
					values (?,?,?,?,?,null,?)
					""", database.nextId(), spec.key(), spec.value(), spec.unit(), sourceKey,
					variantId);
		}
	}

	private void insertImages(long variantId, String sourceKey, CatalogImportItem item) {
		for (int index = 0; index < item.imageUrls().size(); index++) {
			jdbc.update("""
					insert into catalog_image(image_id,variant_id,source_key,image_url,source_url,collected_at,is_primary)
					values (?,?,?,?,?,?,?)
					""", database.nextId(), variantId, sourceKey, item.imageUrls().get(index), item.sourceUrl(),
					UtcJdbc.timestamp(item.collectedAt()), index == 0);
		}
	}

	private CatalogImportItem fromJson(String json) {
		try {
			return objectMapper.readValue(json, CatalogImportItem.class);
		} catch (JsonProcessingException exception) {
			throw new IllegalStateException("Stored catalog preview payload is invalid", exception);
		}
	}

	private String json(Object item) {
		try {
			return objectMapper.writeValueAsString(item);
		} catch (JsonProcessingException exception) {
			throw new IllegalArgumentException("Catalog preview could not be serialized", exception);
		}
	}

	private BatchState mapBatch(ResultSet rs, int row) throws SQLException {
		Timestamp importedAt = UtcJdbc.getTimestamp(rs, "imported_at");
		return new BatchState(rs.getLong("batch_id"), rs.getString("source_key"),
				rs.getString("source_location"), rs.getString("content_hash"),
				UtcJdbc.getTimestamp(rs, "collected_at").toInstant(), rs.getString("batch_status"),
				rs.getInt("add_count"), rs.getInt("update_count"), rs.getInt("skip_count"),
				rs.getInt("review_count"), importedAt == null ? null : importedAt.toInstant(), rs.getString("normalization_version"));
	}

	private SourceMatch mapSourceMatch(ResultSet rs, int row) throws SQLException {
		return new SourceMatch(rs.getLong("variant_id"), rs.getString("record_hash"),
				rs.getString("sku"), UtcJdbc.getTimestamp(rs, "collected_at").toInstant(),
				rs.getLong("product_id"), rs.getString("category"), rs.getString("product_key"));
	}

	private static Long nullableLong(ResultSet rs, String name) throws SQLException {
		long value = rs.getLong(name);
		return rs.wasNull() ? null : value;
	}

	private static int count(List<PreparedItem> items, String action) {
		return (int) items.stream().filter(item -> item.action().equals(action)).count();
	}

	private static String normalizeAssignedSku(String assignedSku) {
		if (assignedSku == null || assignedSku.isBlank()) {
			throw new IllegalArgumentException("An approved item without a source SKU needs assignedSku");
		}
		return assignedSku.trim().toUpperCase(java.util.Locale.ROOT).replaceAll("\\s+", "-");
	}

	public record PreparedItem(CatalogImportItem item, String action, String reviewReason) {
		public PreparedItem {
			Objects.requireNonNull(item, "item");
			Objects.requireNonNull(action, "action");
		}
	}

	public record SourceMatch(long variantId, String recordHash, String sku,
			Instant collectedAt, long productId, String category, String productKey) {
	}

	public record ApplyItemResult(boolean applied, Long variantId, String reviewReason) {
	}

	public record BatchState(long batchId, String sourceKey, String sourceLocation,
			String contentHash, Instant collectedAt, String status, int addCount, int updateCount,
			int skipCount, int reviewCount, Instant importedAt, String normalizationVersion) {
	}

	public record IndexDocument(long variantId, String sku, String productName, String brand,
			String category, String primaryImage, String specifications, String images, long productId,
			List<Map<String,Object>> technicalSpecifications, List<Map<String,Object>> dataSources) {
	}
	public record ImageIndexDocument(long variantId,long productId,String sku,String productName,String brand,String category,
			List<Map<String,Object>> images,List<Map<String,Object>> dataSources) {}

}
