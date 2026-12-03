package techzone.infrastructure;

import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import techzone.application.service.*;

@Repository
public class LicensedCatalogImageRepository {
	private final TechZoneDatabase database;
	private final JdbcTemplate jdbc;
	private final CatalogApprovalPolicy policy;
	public LicensedCatalogImageRepository(TechZoneDatabase database,CatalogApprovalPolicy policy) {
		this.database=database; this.jdbc=new JdbcTemplate(database.dataSource()); this.policy=policy;
	}
	public void requireRightsReviewer(String subject) {
		// The local demo imports acquired web references without a human review step.
		// This actor records automation, never a claim of independently approved rights.
		if ("AUTO_WEB_IMAGE_IMPORT".equals(subject)) {
			Boolean allowed=jdbc.queryForObject("select "+policy.syntheticDataAllowedSql()
					+" and exists(select 1 from catalog_environment where singleton and environment='DEMO')",Boolean.class);
			if(Boolean.TRUE.equals(allowed)) return;
			throw new IllegalArgumentException("Automatic web image acquisition requires a DEMO database and non-production demo/test profile");
		}
		Integer count=jdbc.queryForObject("""
				select count(*) from user_account a where a.auth_subject=? and a.account_status='ACTIVE'
				and exists(select 1 from user_account_role r where r.user_id=a.user_id and r.role_code='STORE_MANAGER')
				""",Integer.class,subject);
		if(count==null || count!=1) throw new IllegalArgumentException("Image rights reviewer must be ACTIVE STORE_MANAGER");
	}
	@Transactional
	public LicensedCatalogImageImportService.Result importApproved(LicensedCatalogImageManifest manifest,String hash,
			List<LicensedCatalogImageImportService.PreparedImage> images) {
		requireRightsReviewer(manifest.reviewedBy());
		policy.validate(new CatalogApprovalManifest(manifest.sourceKey(),hash,List.of(),manifest.purpose(),manifest.reviewedBy(),manifest.reviewedAt()));
		int added=0,bindings=0,skipped=0;
		for(var prepared:images.stream().sorted(Comparator.comparing(p -> p.image().sourceItemKey())).toList()) {
			var image=prepared.image(); var raster=prepared.raster();
			jdbc.query("select pg_advisory_xact_lock(hashtextextended(?,0))",rs -> {rs.next();return null;},"IMAGE:"+raster.sha256());
			var existing=jdbc.queryForList("select * from catalog_image_asset where source_key=? and source_item_key=? for update",manifest.sourceKey(),image.sourceItemKey());
			long asset;
			if(existing.isEmpty()) {
				if(!jdbc.queryForList("select asset_id from catalog_image_asset where content_sha256=?",Long.class,raster.sha256()).isEmpty())
					throw new IllegalArgumentException("Duplicate image content with another source identity requires review");
				asset=database.nextId();
				jdbc.update("""
						insert into catalog_image_asset(asset_id,source_key,source_item_key,source_url,collected_at,content_sha256,image_url,
						media_type,width,height,license_code,license_url,attribution,rights_evidence,purpose,reviewed_by,reviewed_at,manifest_hash)
						values (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
						""",asset,manifest.sourceKey(),image.sourceItemKey(),image.sourceUrl(),UtcJdbc.timestamp(manifest.collectedAt()),raster.sha256(),prepared.imageUrl(),
						raster.mediaType(),raster.width(),raster.height(),image.licenseCode(),image.licenseUrl(),image.attribution(),image.rightsEvidence(),manifest.purpose(),manifest.reviewedBy(),UtcJdbc.timestamp(manifest.reviewedAt()),hash);
				added++;
			} else {
				var row=existing.getFirst();
				if(!raster.sha256().equals(row.get("content_sha256")) || !image.sourceUrl().equals(row.get("source_url"))
						|| !image.licenseCode().equals(row.get("license_code")) || !image.licenseUrl().equals(row.get("license_url"))
						|| !image.attribution().equals(row.get("attribution")) || !image.rightsEvidence().equals(row.get("rights_evidence"))
						|| !manifest.purpose().equals(row.get("purpose"))) throw new IllegalArgumentException("Image source/rights changed; independent review is required");
				asset=((Number)row.get("asset_id")).longValue(); skipped++;
			}
			for(var binding:image.bindings().stream().sorted(Comparator.comparing(LicensedCatalogImageManifest.Binding::targetSku)).toList()) {
				var target=jdbc.queryForList("select variant_id,product_id from product_variant where sku=? for update",binding.targetSku());
				if(target.size()!=1) throw new IllegalArgumentException("Unknown image target SKU: "+binding.targetSku());
				var row=target.getFirst(); boolean model="PRODUCT".equals(binding.scope());
				bindings+=jdbc.update("""
						insert into catalog_image_binding(binding_id,asset_id,product_id,variant_id,manifest_hash,reviewed_by,reviewed_at)
						values (?,?,?,?,?,?,?) on conflict do nothing
						""",database.nextId(),asset,model?row.get("product_id"):null,model?null:row.get("variant_id"),hash,manifest.reviewedBy(),UtcJdbc.timestamp(manifest.reviewedAt()));
			}
		}
		return new LicensedCatalogImageImportService.Result(added,bindings,skipped,hash);
	}
}
