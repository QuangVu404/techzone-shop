package techzone.infrastructure;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
/** Short live commercial-gate read for operational readiness, no encoder transaction. */
@Repository
public class MainCatalogStatus {
    private final JdbcTemplate jdbc;
    private final CatalogApprovalPolicy policy;
    public MainCatalogStatus(TechZoneDatabase db,CatalogApprovalPolicy policy){this.jdbc=new JdbcTemplate(db.dataSource());this.policy=policy;}
    public long eligibleVariants(){return jdbc.queryForObject("select count(*) from product_variant v join product p using(product_id) where p.is_active and "+policy.eligibilitySql("v"),Long.class);}
}
