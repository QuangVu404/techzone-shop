package techzone.domain.discovery;

import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import techzone.domain.catalog.CompatibilityRule;
import techzone.domain.catalog.ProductVariant;
import techzone.domain.customer.Customer;

/**
 * Store candidateVariantIds as a serialized JSON array. Interpret the contents as domain collection values through the persistence adapter.
 */
public class RecommendationList {
	private long _id;
	private UUID _requestId;
	private java.util.List<java.lang.Long> _candidateVariantIds;
	private java.lang.String _strategy;
	private java.lang.String _modelVersion;
	private Instant _generatedAt;
	private List<CompatibilityRule> _rules = List.of();
	private String _personalizationSource = "NONE";
	public Customer _customer;
	public ProductVariant _primaryVariant;

	public RecommendationList() {
	}

	public RecommendationList(UUID requestId, String strategy, String modelVersion, Instant generatedAt,
			Customer customer, ProductVariant primaryVariant, Collection<CompatibilityRule> rules) {
		_requestId = Objects.requireNonNull(requestId, "requestId");
		_strategy = requireText(strategy, "strategy");
		_modelVersion = modelVersion == null || modelVersion.isBlank() ? null : modelVersion.trim();
		_generatedAt = Objects.requireNonNull(generatedAt, "generatedAt");
		_customer = customer;
		_primaryVariant = Objects.requireNonNull(primaryVariant, "primaryVariant");
		_rules = List.copyOf(Objects.requireNonNull(rules, "rules"));
		LinkedHashSet<Long> ids = new LinkedHashSet<>();
		for (CompatibilityRule rule : _rules) {
			CompatibilityRule nonNullRule = Objects.requireNonNull(rule, "rule");
			if (!nonNullRule.matches(_primaryVariant.getVariantId(),
					nonNullRule.getAccessoryVariant().getVariantId())) {
				throw new IllegalArgumentException("Recommendation rule does not match the primary variant");
			}
			if (!ids.add(nonNullRule.getAccessoryVariant().getVariantId())) {
				throw new IllegalArgumentException("Recommendation contains a duplicate accessory variant");
			}
		}
		_candidateVariantIds = List.copyOf(ids);
	}

	public void assignId(long id) {
		if (_id != 0 || id <= 0) {
			throw new IllegalStateException("Recommendation identity can only be assigned once");
		}
		_id = id;
	}

	public long getId() {
		return _id;
	}

	public UUID getRequestId() {
		return _requestId;
	}

	public List<Long> getCandidateVariantIds() {
		return List.copyOf(_candidateVariantIds);
	}

	public String getStrategy() {
		return _strategy;
	}

	public String getModelVersion() {
		return _modelVersion;
	}
	public void markPersonalized(String source) {
		if(!java.util.Set.of("LIVE","DEMO_SYNTHETIC").contains(source)
				|| !java.util.Set.of("HYBRID","COLLABORATIVE").contains(_strategy))throw new IllegalArgumentException("Invalid personalization provenance");
		_personalizationSource=source;
	}
	public boolean isPersonalized(){return !"NONE".equals(_personalizationSource);}
	public String getPersonalizationSource(){return _personalizationSource;}

	public Instant getGeneratedAt() {
		return _generatedAt;
	}

	public Customer getCustomer() {
		return _customer;
	}

	public ProductVariant getPrimaryVariant() {
		return _primaryVariant;
	}

	public List<CompatibilityRule> getRules() {
		return List.copyOf(_rules);
	}

	private static String requireText(String value, String name) {
		String text = Objects.requireNonNull(value, name).trim();
		if (text.isEmpty()) {
			throw new IllegalArgumentException(name + " must not be blank");
		}
		return text;
	}
}
