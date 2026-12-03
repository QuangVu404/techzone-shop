package techzone.infrastructure;

import org.springframework.stereotype.Component;

/** Selects the parser for a configured, versioned catalog source. */
@Component
public class CatalogSourceRouter {
	private final TechZoneFixtureFeedSource fixtureSource;
	private final TechApiCatalogSource techApiSource;

	public CatalogSourceRouter(TechZoneFixtureFeedSource fixtureSource,
			TechApiCatalogSource techApiSource) {
		this.fixtureSource = fixtureSource;
		this.techApiSource = techApiSource;
	}

	public TechZoneFixtureFeedSource.LoadedFeed load(String sourceKey, String location) {
		return TechApiCatalogSource.SOURCE_KEY.equals(sourceKey)
				? techApiSource.load(sourceKey, location)
				: fixtureSource.load(sourceKey, location);
	}

	public String fingerprint(String sourceKey, String location) {
		return TechApiCatalogSource.SOURCE_KEY.equals(sourceKey)
				? techApiSource.fingerprint(location)
				: fixtureSource.fingerprint(location);
	}

	public TechZoneFixtureFeedSource.CatalogApprovalPayload loadApproval(String location) {
		return fixtureSource.loadApproval(location);
	}
}
