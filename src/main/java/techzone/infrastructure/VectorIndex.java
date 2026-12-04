package techzone.infrastructure;

import java.util.List;

public interface VectorIndex {

	public java.util.List<java.lang.Long> nearest(java.lang.String aQuery, int aLimit);

	/** Reorder only supplied eligible identities; implementations must not retrieve a global top-K. */
	default List<Long> nearestWithin(String query, List<Long> eligibleIds, int limit) {
		throw new IllegalStateException("Candidate-restricted ranking is unavailable");
	}
}
