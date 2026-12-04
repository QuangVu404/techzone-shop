package techzone.infrastructure;

import java.time.Instant;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import techzone.application.service.CatalogApprovalManifest;

/** CLI approval files are supplied by a trusted TechZone operator, never by the crawler or public HTTP. */
@Component
public class CatalogApprovalPolicy {
	private final JdbcTemplate jdbc;
	private final boolean syntheticProfile;
	private final boolean strictProduction;

	public CatalogApprovalPolicy(TechZoneDatabase database, Environment environment) {
		jdbc = new JdbcTemplate(database.dataSource());
		strictProduction=environment.acceptsProfiles(Profiles.of("prod","production"));
		syntheticProfile = environment.acceptsProfiles(Profiles.of("test", "demo"))
				&& !environment.acceptsProfiles(Profiles.of("prod", "production"));
	}

	public void validate(CatalogApprovalManifest manifest) {
		if ("SYNTHETIC_TEST".equals(manifest.purpose())) {
			if (!syntheticProfile) {
				throw new IllegalArgumentException("SYNTHETIC_TEST requires a test/demo profile AND a test/demo database");
			}
			String databaseEnvironment = jdbc.queryForObject(
					"select environment from catalog_environment where singleton", String.class);
			if (!syntheticProfile || !("TEST".equals(databaseEnvironment) || "DEMO".equals(databaseEnvironment))) {
				throw new IllegalArgumentException("SYNTHETIC_TEST requires a test/demo profile AND a test/demo database");
			}
			return;
		}
		if (!"PRODUCTION".equals(manifest.purpose()) || manifest.reviewedBy() == null
				|| manifest.reviewedBy().isBlank() || manifest.reviewedAt() == null
				|| manifest.reviewedAt().isAfter(Instant.now())) {
			throw new IllegalArgumentException("Independent TechZone commercial review is required (purpose, reviewedBy, reviewedAt)");
		}
		Integer reviewers = jdbc.queryForObject("""
				select count(*) from user_account a where a.auth_subject=? and a.account_status='ACTIVE'
				and exists(select 1 from user_account_role r where r.user_id=a.user_id
				and r.role_code in ('SALES_STAFF','STORE_MANAGER'))
				""", Integer.class, manifest.reviewedBy());
		if (reviewers == null || reviewers != 1) {
			throw new IllegalArgumentException("Commercial reviewer must be ACTIVE SALES_STAFF or STORE_MANAGER");
		}
	}

	public String eligibilitySql(String variantAlias) {
		return "catalog_variant_commercially_allowed(" + variantAlias + ".variant_id," + syntheticProfile + ")"
			+(strictProduction?" and exists(select 1 from catalog_commercial_decision main_approval where main_approval.variant_id="+variantAlias+".variant_id and main_approval.decision='APPROVED' and main_approval.sellable)":"");
	}
	public String indexScope() {
		return jdbc.queryForObject("select current_database() || ':' || environment from catalog_environment where singleton",String.class)
				+ ":syntheticProfile=" + syntheticProfile+(strictProduction?":approvalPolicy=main-v1":"");
	}
	public String syntheticDataAllowedSql() {
		return "("+syntheticProfile+" and exists(select 1 from catalog_environment where singleton and environment in ('TEST','DEMO')))";
	}
	public boolean syntheticDataAllowed() {
		return Boolean.TRUE.equals(jdbc.queryForObject("select "+syntheticDataAllowedSql(),Boolean.class));
	}
}
