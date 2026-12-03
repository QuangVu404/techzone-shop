package techzone.infrastructure;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import techzone.domain.catalog.ProductVariant;

@Component
@ConditionalOnProperty(name = "techzone.recommendation.ranking-enabled", havingValue = "true")
public class RankingAdapter {
	private final VectorIndex _vectorIndex;

	public RankingAdapter(VectorIndex vectorIndex) {
		_vectorIndex = Objects.requireNonNull(vectorIndex, "vectorIndex");
	}

	public java.util.List<ProductVariant> rank(List<ProductVariant> aCandidates, java.lang.String aQuery, int aLimit) {
		Objects.requireNonNull(aCandidates, "candidates");
		if (aLimit <= 0) {
			throw new IllegalArgumentException("limit must be positive");
		}
		Map<Long, ProductVariant> eligible = new LinkedHashMap<>();
		for (ProductVariant candidate : aCandidates) {
			ProductVariant nonNullCandidate = Objects.requireNonNull(candidate, "candidate");
			eligible.putIfAbsent(nonNullCandidate.getVariantId(), nonNullCandidate);
		}
		if (eligible.isEmpty()) {
			return List.of();
		}

		List<Long> rankedIds = Objects.requireNonNull(
				_vectorIndex.nearest(aQuery == null ? "" : aQuery, Math.min(aLimit, eligible.size())),
				"rankedIds");
		LinkedHashMap<Long, ProductVariant> ordered = new LinkedHashMap<>();
		for (Long rankedId : rankedIds) {
			ProductVariant candidate = rankedId == null ? null : eligible.get(rankedId);
			if (candidate == null) {
				throw new IllegalStateException("Ranking returned a variant outside the eligible set: " + rankedId);
			}
			ordered.putIfAbsent(rankedId, candidate);
		}
		for (ProductVariant candidate : eligible.values()) {
			ordered.putIfAbsent(candidate.getVariantId(), candidate);
		}
		return ordered.values().stream().limit(Math.min(aLimit, eligible.size())).toList();
	}

	public String modelVersion() {
		return getClass().getSimpleName();
	}
}
