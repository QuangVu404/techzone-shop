package techzone.infrastructure;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import techzone.application.service.CatalogApprovalManifest;

class CatalogApprovalPolicyTest {
	private CatalogApprovalPolicy policy(String... profiles) {
		TechZoneDatabase database = mock(TechZoneDatabase.class);
		when(database.dataSource()).thenReturn(mock(javax.sql.DataSource.class));
		MockEnvironment environment = new MockEnvironment();
		environment.setActiveProfiles(profiles);
		return new CatalogApprovalPolicy(database, environment);
	}

	@Test
	void missingReviewCannotBeInterpretedAsProductionApproval() {
		assertThatThrownBy(() -> policy().validate(new CatalogApprovalManifest("TECHAPI_CC_BY_SA_V1", "a".repeat(64), List.of())))
				.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Independent TechZone");
	}

	@Test
	void syntheticManifestIsBlockedInDefaultAndMixedProductionProfiles() {
		var manifest = new CatalogApprovalManifest("TECHAPI_CC_BY_SA_V1", "a".repeat(64), List.of(),
				"SYNTHETIC_TEST", null, null);
		assertThatThrownBy(() -> policy().validate(manifest)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> policy("test", "production").validate(manifest)).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void futureReviewIsRejectedBeforeConsultingTheReviewerAccount() {
		assertThatThrownBy(() -> policy().validate(new CatalogApprovalManifest("TECHAPI_CC_BY_SA_V1", "a".repeat(64),
				List.of(), "PRODUCTION", "manager", Instant.now().plusSeconds(3600))))
				.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Independent TechZone");
	}
}
