package techzone.infrastructure;

import org.springframework.stereotype.Component;

/** Selects the parser for a configured, versioned catalog source. */
@Component
public class CatalogSourceRouter {
	private final TechZoneFixtureFeedSource fixtureSource;

	public CatalogSourceRouter(TechZoneFixtureFeedSource fixtureSource) {
		this.fixtureSource = fixtureSource;
	}

	public TechZoneFixtureFeedSource.LoadedFeed load(String sourceKey, String location) {
		return fixtureSource.load(sourceKey, location);
	}

	public String fingerprint(String sourceKey, String location) {
		return fixtureSource.fingerprint(location);
	}

	public TechZoneFixtureFeedSource.CatalogApprovalPayload loadApproval(String location) {
		return fixtureSource.loadApproval(location);
	}
}
