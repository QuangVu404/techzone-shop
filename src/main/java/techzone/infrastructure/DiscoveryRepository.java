package techzone.infrastructure;

import techzone.domain.discovery.SearchRequest;
import techzone.domain.discovery.RecommendationList;
import java.util.List;
import techzone.domain.discovery.InteractionEvent;
import java.util.Objects;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class DiscoveryRepository {
	private final TechZoneDatabase _techZoneDatabase;
	private final JdbcTemplate jdbc;

	public DiscoveryRepository(TechZoneDatabase techZoneDatabase) {
		_techZoneDatabase = techZoneDatabase;
		jdbc = new JdbcTemplate(techZoneDatabase.dataSource());
	}

	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public void saveSearchRequest(SearchRequest aRequest) {
		Long customerId = aRequest.getCustomer() == null ? null : aRequest.getCustomer().getCustomerId();
		jdbc.update("""
				insert into search_request(search_request_id, request_id, query_text, filters, sort_by,
				                           page, requested_at, page_size, customer_id)
				values (?, ?, ?, ?, ?, ?, ?, ?, ?)
				""", _techZoneDatabase.nextId(), aRequest.getRequestId().toString(),
				nullIfBlank(aRequest.getQueryText()), nullIfBlank(aRequest.getFilters()),
				aRequest.getSortBy(), aRequest.getPage(), UtcJdbc.timestamp(aRequest.getRequestedAt()),
				aRequest.getPageSize(), customerId);
	}

	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public void saveRecommendationList(RecommendationList aRecommendations) {
		RecommendationList recommendations = Objects.requireNonNull(aRecommendations, "recommendations");
		if (recommendations.getId() == 0) {
			recommendations.assignId(_techZoneDatabase.nextId());
		}
		Long customerId = recommendations.getCustomer() == null
				? null : recommendations.getCustomer().getCustomerId();
		String candidateIds = recommendations.getCandidateVariantIds().stream()
				.map(String::valueOf).collect(Collectors.joining(",", "[", "]"));
		jdbc.update("""
				insert into recommendation_list(recommendation_list_id, request_id, candidate_variant_ids,
				                                strategy, model_version, generated_at,
				                                primary_variant_id, customer_id)
				values (?, ?, ?, ?, ?, ?, ?, ?)
				""", recommendations.getId(), recommendations.getRequestId().toString(), candidateIds,
				recommendations.getStrategy(), recommendations.getModelVersion(),
				UtcJdbc.timestamp(recommendations.getGeneratedAt()),
				recommendations.getPrimaryVariant().getVariantId(), customerId);
	}

	public java.util.List<InteractionEvent> findRecentEvents(long aCustomerId, int aLimit) {
		throw new UnsupportedOperationException();
	}

	private static String nullIfBlank(String value) {
		return value == null || value.isBlank() ? null : value;
	}
}
