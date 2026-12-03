package techzone.infrastructure;

import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** Read-only metadata for current eligible SKU IDs supplied by the catalog use case. */
@Repository
public class CatalogDisplayRepository {
    private final NamedParameterJdbcTemplate jdbc;
    private final CatalogApprovalPolicy policy;
    private final LicensedCatalogImageStore images;
    public CatalogDisplayRepository(TechZoneDatabase db,CatalogApprovalPolicy policy,LicensedCatalogImageStore images) {
        jdbc=new NamedParameterJdbcTemplate(db.dataSource());this.policy=policy;this.images=images;
    }
    public List<Availability> availability(List<Long> ids) {
        if(ids.isEmpty()) return List.of();
        return jdbc.query("select v.variant_id,coalesce(sum(b.available_qty),0)::integer as quantity from product_variant v left join inventory_balance b using(variant_id) where v.variant_id in (:ids) group by v.variant_id order by v.variant_id",
                java.util.Map.of("ids",ids),(rs,n) -> new Availability(rs.getLong(1),rs.getInt(2)));
    }
    public List<Image> images(List<Long> ids) {
        if(ids.isEmpty()) return List.of();
        return jdbc.query("""
                select distinct v.variant_id,a.asset_id,a.image_url,a.content_sha256,a.source_url,a.license_code,a.license_url,a.attribution
                from product_variant v join catalog_image_binding b on b.product_id=v.product_id or b.variant_id=v.variant_id
                join catalog_image_asset a using(asset_id) where v.variant_id in (:ids)
                and (a.purpose='PRODUCTION' or (a.purpose='SYNTHETIC_TEST' and
                """+policy.syntheticDataAllowedSql()+")) order by v.variant_id,a.asset_id",java.util.Map.of("ids",ids),
                (rs,n) -> new Image(rs.getLong(1),rs.getString(3),rs.getString(4),rs.getString(5),rs.getString(6),rs.getString(7),rs.getString(8)))
                .stream().filter(i -> images.isPublishedValid(i.imageUrl(),i.sha256())).toList();
    }
    public List<Source> sources(List<Long> ids) {
        if(ids.isEmpty()) return List.of();
        return jdbc.query("select variant_id,source_key,source_url,collected_at from catalog_variant_provenance where variant_id in (:ids) order by variant_id,source_key",
                java.util.Map.of("ids",ids),(rs,n) -> new Source(rs.getLong(1),rs.getString(2),rs.getString(3),UtcJdbc.getTimestamp(rs,"collected_at").toInstant()));
    }
    public record Availability(long variantId,int sellableQuantity) {}
    public record Image(long variantId,String imageUrl,String sha256,String sourceUrl,String license,String licenseUrl,String attribution) {}
    public record Source(long variantId,String sourceKey,String sourceUrl,Instant collectedAt) {}
}
