package techzone.infrastructure;

import techzone.domain.discovery.SearchRequest;
import techzone.domain.discovery.RecommendationList;
import techzone.domain.discovery.InteractionEvent;
import java.util.*;
import java.time.Instant;
import techzone.domain.customer.Customer;
import techzone.application.service.RecommendationAccessDeniedException;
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
		if(aLimit<1 || aLimit>500)throw new IllegalArgumentException("Event limit must be 1..500");
		Customer customer=requireActiveCustomer(aCustomerId);
		return jdbc.query("""
		 select e.* from interaction_event e join personalization_profile p using(customer_id)
		 where e.customer_id=? and p.enabled and e.consent_scope='PERSONALIZATION'
		 and e.occurred_at>=p.consented_at and e.occurred_at>=timezone('UTC',now())-interval '90 days'
		 and e.variant_id is not null and e.event_type in ('VIEW','ADD_TO_CART')
		 and (e.event_source in ('LIVE_UI','CART_SUCCESS') or (p.purpose='SYNTHETIC_TEST' and e.event_source='DEMO_FIXTURE'))
		 order by e.occurred_at desc,e.event_id desc limit ?
		 """,(rs,n)->new InteractionEvent(rs.getLong("event_id"),customer,rs.getLong("variant_id"),
		 rs.getString("event_type"),rs.getString("event_source"),rs.getString("consent_scope"),
		 UtcJdbc.getTimestamp(rs,"occurred_at").toInstant(),rs.getString("event_key")==null?null:UUID.fromString(rs.getString("event_key"))),aCustomerId,aLimit);
	}

	public Customer requireActiveCustomer(long id) {
		if(id<=0)throw new IllegalArgumentException("Invalid customer identity");
		var rows=jdbc.query("""
		 select u.* from app_user u join customer c on c.customer_id=u.user_id
		 join user_account a on a.user_id=c.customer_id where c.customer_id=? and a.account_status='ACTIVE'
		 """,(rs,n)->new Customer(rs.getLong("user_id"),rs.getString("email"),rs.getString("phone_number"),
		 UtcJdbc.getTimestamp(rs,"created_at").toInstant(),UtcJdbc.getTimestamp(rs,"updated_at").toInstant()),id);
		if(rows.size()!=1)throw new RecommendationAccessDeniedException("An active customer is required");
		return rows.getFirst();
	}
	public Preferences preferences(long customerId) {
		var rows=jdbc.query("select * from personalization_profile where customer_id=?",(rs,n)->new Preferences(rs.getBoolean("enabled"),
		 rs.getString("purpose"),rs.getTimestamp("consented_at")==null?null:UtcJdbc.getTimestamp(rs,"consented_at").toInstant(),
		 UtcJdbc.getTimestamp(rs,"updated_at").toInstant()),customerId);
		return rows.isEmpty()?new Preferences(false,"LIVE",null,null):rows.getFirst();
	}
	@Transactional(propagation=Propagation.REQUIRES_NEW)
	public Preferences updatePreferences(long customerId,boolean enabled) {
		requireActiveCustomer(customerId);
		jdbc.update("""
		 insert into personalization_profile(customer_id,enabled,consented_at,updated_at,purpose)
		 values(?,?,case when ? then timezone('UTC',clock_timestamp()) else null end,timezone('UTC',clock_timestamp()),'LIVE')
		 on conflict(customer_id) do update set enabled=excluded.enabled,
		 consented_at=case when not personalization_profile.enabled and excluded.enabled then excluded.updated_at else personalization_profile.consented_at end,
		 updated_at=excluded.updated_at
		 """,customerId,enabled,enabled);
		if(!enabled)jdbc.update("delete from interaction_event where customer_id=? and consent_scope='PERSONALIZATION'",customerId);
		return preferences(customerId);
	}
	/** Locks the consent row so revoke/delete cannot race an in-flight insert. */
	@Transactional(propagation=Propagation.REQUIRES_NEW)
	public boolean recordInteraction(long customerId,long variantId,String type,String source,UUID key,boolean allowSynthetic) {
		Customer customer=requireActiveCustomer(customerId);
		var event=new InteractionEvent(_techZoneDatabase.nextId(),customer,variantId,type,source,"PERSONALIZATION",Instant.now(),Objects.requireNonNull(key));
		var rows=jdbc.queryForList("select enabled,purpose from personalization_profile where customer_id=? for update",customerId);
		if(rows.isEmpty() || !Boolean.TRUE.equals(rows.getFirst().get("enabled"))
			|| (!allowSynthetic && "SYNTHETIC_TEST".equals(rows.getFirst().get("purpose"))))return false;
		var previous=jdbc.queryForList("select variant_id,event_type,event_source from interaction_event where customer_id=? and event_key=?",customerId,key.toString());
		if(!previous.isEmpty()) {
		 var old=previous.getFirst();
		 if(((Number)old.get("variant_id")).longValue()!=variantId || !type.equals(old.get("event_type")) || !source.equals(old.get("event_source")))
		  throw new IllegalArgumentException("Event key was already used for different content");
		 return false;
		}
		if("VIEW".equals(type) && Boolean.TRUE.equals(jdbc.queryForObject("""
		 select exists(select 1 from interaction_event where customer_id=? and variant_id=? and event_type='VIEW'
		 and consent_scope='PERSONALIZATION' and occurred_at>=timezone('UTC',now())-interval '60 seconds')
		 """,Boolean.class,customerId,variantId)))return false;
		jdbc.update("""
		 insert into interaction_event(event_id,variant_id,event_type,event_source,consent_scope,occurred_at,customer_id,event_key)
		 values(?,?,?,?,?,?,?,?)
		 """,event.getEventId(),variantId,type,source,event.getConsentScope(),UtcJdbc.timestamp(event.getOccurredAt()),customerId,key.toString());
		jdbc.update("""
		 delete from interaction_event where customer_id=? and consent_scope='PERSONALIZATION' and
		 (occurred_at<timezone('UTC',now())-interval '90 days' or event_id not in
		 (select event_id from interaction_event where customer_id=? and consent_scope='PERSONALIZATION' order by occurred_at desc,event_id desc limit 500))
		 """,customerId,customerId);
		return true;
	}
	/** One bounded query: at most 200 peers x 100 item affinities; max weight prevents refresh inflation. */
	public Map<Long,Map<Long,Double>> affinities(long customerId,boolean peers) {
		String selection=peers?"p.customer_id<>? and p.purpose='LIVE'":"p.customer_id=?";
		String sql="""
		 with profiles as (
		 select p.customer_id,p.consented_at,p.purpose from personalization_profile p join user_account a on a.user_id=p.customer_id
		 where p.enabled and a.account_status='ACTIVE' and
		 """+selection+" order by p.updated_at desc,p.customer_id limit "+(peers?200:1)+"""
		 ), signals as (
		 select p.customer_id,s.variant_id,s.weight from profiles p cross join lateral (
		 (select e.variant_id,case e.event_type when 'ADD_TO_CART' then 3.0 else 1.0 end weight
		 from interaction_event e where e.customer_id=p.customer_id and e.consent_scope='PERSONALIZATION'
		 and e.event_type in ('VIEW','ADD_TO_CART') and e.variant_id is not null
		 and (e.event_source in ('LIVE_UI','CART_SUCCESS') or (p.purpose='SYNTHETIC_TEST' and e.event_source='DEMO_FIXTURE'))
		 and e.occurred_at>=p.consented_at and e.occurred_at>=timezone('UTC',now())-interval '90 days'
		 order by e.occurred_at desc,e.event_id desc limit 500)
		 union all
		 (select i.variant_id,5.0 weight from sales_order o join order_item i using(order_id)
		 where o.customer_id=p.customer_id and o.order_status='CONFIRMED' and o.created_at>=p.consented_at
		 and o.created_at>=timezone('UTC',now())-interval '90 days'
		 order by o.created_at desc,i.order_item_id desc limit 1000)
		 ) s
		 ), weighted as (select customer_id,variant_id,max(weight) weight from signals group by customer_id,variant_id),
		 limited as (select *,row_number() over(partition by customer_id order by weight desc,variant_id) n from weighted)
		 select customer_id,variant_id,weight from limited where n<=100 order by customer_id,variant_id
		 """;
		Map<Long,Map<Long,Double>> result=new LinkedHashMap<>();
		jdbc.query(sql,rs->{result.computeIfAbsent(rs.getLong("customer_id"),id->new TreeMap<>()).put(rs.getLong("variant_id"),rs.getDouble("weight"));},customerId);
		return result;
	}
	public Map<String,Long> variantIdsBySku(List<String> skus) {
		if(skus.isEmpty() || skus.size()>200)throw new IllegalArgumentException("Invalid cohort SKU bound");
		Map<String,Long> result=new TreeMap<>();
		jdbc.query("select sku,variant_id from product_variant where sku in ("+String.join(",",Collections.nCopies(skus.size(),"?"))+")",
		 rs->{result.put(rs.getString("sku"),rs.getLong("variant_id"));},skus.toArray());
		return result;
	}
	public record Preferences(boolean enabled,String purpose,Instant consentedAt,Instant updatedAt) {}

	private static String nullIfBlank(String value) {
		return value == null || value.isBlank() ? null : value;
	}
}
