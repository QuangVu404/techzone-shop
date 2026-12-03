package techzone.infrastructure;

import techzone.domain.catalog.ProductVariant;
import java.util.List;
import techzone.domain.discovery.SearchRequest;
import techzone.domain.catalog.TechnicalSpec;
import techzone.domain.catalog.CompatibilityRule;
import techzone.domain.catalog.Product;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class CatalogRepository {
	private static final String VARIANT_SELECT = """
			select v.variant_id, v.sku, v.variant_name, v.price, v.sale_price, v.warranty_months,
			       p.product_id, p.product_name, p.brand_name, p.category, p.description, p.image_url, p.is_active,
			       """ + ProductJdbcMapper.columns("c", "s", "pe", "ma") + """
			       case when c.product_id is not null then 'COMPUTER'
			            when s.product_id is not null then 'SMARTPHONE'
			            when pe.product_id is not null then 'PERIPHERAL'
			            when ma.product_id is not null then 'MOBILE_ACCESSORY' end as product_type
			from product_variant v
			join product p on p.product_id = v.product_id
			left join computer c on c.product_id = p.product_id
			left join smartphone s on s.product_id = p.product_id
			left join peripheral pe on pe.product_id = p.product_id
			left join mobile_accessory ma on ma.product_id = p.product_id
			""";
	private static final String PRODUCT_SELECT = """
			select p.product_id, p.product_name, p.brand_name, p.category, p.description, p.image_url, p.is_active,
			       """ + ProductJdbcMapper.columns("c", "s", "pe", "ma") + """
			       case when c.product_id is not null then 'COMPUTER'
			            when s.product_id is not null then 'SMARTPHONE'
			            when pe.product_id is not null then 'PERIPHERAL'
			            when ma.product_id is not null then 'MOBILE_ACCESSORY' end as product_type
			from product p
			left join computer c on c.product_id = p.product_id
			left join smartphone s on s.product_id = p.product_id
			left join peripheral pe on pe.product_id = p.product_id
			left join mobile_accessory ma on ma.product_id = p.product_id
			""";

	private final TechZoneDatabase _techZoneDatabase;
	private final NamedParameterJdbcTemplate jdbc;
	private final CatalogApprovalPolicy approvalPolicy;

	public CatalogRepository(TechZoneDatabase techZoneDatabase, CatalogApprovalPolicy approvalPolicy) {
		_techZoneDatabase = techZoneDatabase;
		jdbc = new NamedParameterJdbcTemplate(techZoneDatabase.dataSource());
		this.approvalPolicy = approvalPolicy;
	}

	public ProductVariant findVariantById(long aVariantId) {
		List<ProductVariant> variants = jdbc.query(VARIANT_SELECT
				+ " where v.variant_id = :variantId and p.is_active and " + approvalPolicy.eligibilitySql("v"),
				Map.of("variantId", aVariantId), this::mapVariant);
		loadTechnicalSpecs(variants);
		return variants.isEmpty() ? null : variants.getFirst();
	}

	/**
	 * Reject only an explicitly modelled, unapproved primary/accessory pair. The current schema has no
	 * mandatory flag, so absence of a rule is not treated as incompatibility.
	 */
	public boolean hasRejectedCompatibilityPair(List<Long> variantIds) {
		if (variantIds == null || variantIds.size() < 2) {
			return false;
		}
		Boolean rejected = jdbc.queryForObject("""
				select exists(
				    select 1 from compatibility_rule rejected
				    where not rejected.is_approved
				      and rejected.primary_variant_id in (:variantIds)
				      and rejected.accessory_variant_id in (:variantIds)

				)
				""", Map.of("variantIds", variantIds), Boolean.class);
		return Boolean.TRUE.equals(rejected);
	}

	public java.util.List<ProductVariant> findVariants(SearchRequest aRequest) {
		Objects.requireNonNull(aRequest, "request");
		SearchCriteria criteria = buildSearchCriteria(aRequest);
		StringBuilder sql = new StringBuilder(VARIANT_SELECT).append(criteria.whereClause());
		MapSqlParameterSource parameters = criteria.parameters();
		sql.append(orderClause(aRequest.getSortBy(), aRequest.getQueryText().isBlank()));
		sql.append(" limit :pageSize offset :offset");
		parameters.addValue("pageSize", aRequest.getPageSize());
		parameters.addValue("offset", aRequest.offset());
		List<ProductVariant> variants = jdbc.query(sql.toString(), parameters, this::mapVariant);
		loadTechnicalSpecs(variants);
		return List.copyOf(variants);
	}

	/**
	 * Count the same eligible relation used by findVariants, before ordering and paging.
	 * Keep this method paired with buildSearchCriteria so a reported total can never use
	 * weaker filters than the page query.
	 */
	public long countVariants(SearchRequest aRequest) {
		Objects.requireNonNull(aRequest, "request");
		SearchCriteria criteria = buildSearchCriteria(aRequest);
		String sql = "select count(*) from (" + VARIANT_SELECT + criteria.whereClause() + ") eligible_variants";
		Long total = jdbc.queryForObject(sql, criteria.parameters(), Long.class);
		if (total == null) {
			throw new IllegalStateException("Catalogue count returned no value");
		}
		return total;
	}

	private SearchCriteria buildSearchCriteria(SearchRequest request) {
		StringBuilder where = new StringBuilder(" where p.is_active and " + approvalPolicy.eligibilitySql("v"));
		MapSqlParameterSource parameters = new MapSqlParameterSource();
		String query = request.getQueryText();
		parameters.addValue("query", query);
		if (!query.isBlank()) {
			where.append(" and (position(lower(:query) in lower(concat_ws(' ', v.sku, v.variant_name, p.product_name, p.brand_name, p.description))) > 0")
					.append(" or exists (select 1 from technical_spec qts where qts.variant_id = v.variant_id")
					.append(" and position(lower(:query) in lower(concat_ws(' ', qts.spec_key, qts.spec_value, qts.unit))) > 0))");
		}

		int specIndex = 0;
		for (Map.Entry<String, String> filter : request.filterValues().entrySet()) {
			String key = filter.getKey();
			String value = filter.getValue();
			switch (key) {
				case "category" -> {
					where.append(" and lower(p.category) = lower(:category)");
					parameters.addValue("category", value);
				}
				case "brand" -> {
					where.append(" and lower(p.brand_name) = lower(:brand)");
					parameters.addValue("brand", value);
				}
				case "minPrice" -> {
					where.append(" and coalesce(v.sale_price, v.price) >= :minPrice");
					parameters.addValue("minPrice", decimal(value, key));
				}
				case "maxPrice" -> {
					where.append(" and coalesce(v.sale_price, v.price) <= :maxPrice");
					parameters.addValue("maxPrice", decimal(value, key));
				}
				case "inStock" -> {
					if (!"true".equalsIgnoreCase(value) && !"false".equalsIgnoreCase(value)) {
						throw new IllegalArgumentException("inStock must be true or false");
					}
					if (Boolean.parseBoolean(value)) {
						where.append(" and exists (select 1 from inventory_balance ib where ib.variant_id = v.variant_id and ib.available_qty > 0)");
					}
				}
				default -> {
					if (!key.startsWith("spec.")) {
						throw new IllegalArgumentException("unsupported filter: " + key);
					}
					boolean minimum = key.endsWith(".min");
					String specKey = key.substring(5, minimum ? key.length() - 4 : key.length()).trim().toUpperCase(Locale.ROOT);
					if (specKey.isEmpty()) {
						throw new IllegalArgumentException("technical specification key must not be blank");
					}
					String suffix = Integer.toString(specIndex++);
					where.append(" and exists (select 1 from technical_spec ts").append(suffix)
							.append(" where ts").append(suffix).append(".variant_id = v.variant_id")
							.append(" and upper(ts").append(suffix).append(".spec_key) = :specKey").append(suffix);
					parameters.addValue("specKey" + suffix, specKey);
					if (minimum) {
						if (!specKey.equals("RAM") && !specKey.equals("STORAGE")) {
							throw new IllegalArgumentException("numeric minimum is supported only for RAM and STORAGE");
						}
						where.append(" and ts").append(suffix).append(".unit = 'GB'")
								.append(" and ts").append(suffix).append(".spec_value::numeric >= :specValue").append(suffix).append(')');
						parameters.addValue("specValue" + suffix, decimal(value, key));
					} else {
						where.append(" and lower(ts").append(suffix).append(".spec_value) = lower(:specValue").append(suffix).append("))");
						parameters.addValue("specValue" + suffix, value);
					}
				}
			}
		}
		return new SearchCriteria(where.toString(), parameters);
	}

	/** Lexical candidates use the same baseline predicate and stable relevance order, before final revalidation. */
	public List<Long> findKeywordCandidateIds(SearchRequest request, int limit) {
		if(limit<1 || limit>1000)throw new IllegalArgumentException("candidate limit must be 1..1000");
		SearchCriteria criteria=buildSearchCriteria(request);
		criteria.parameters().addValue("candidateLimit",limit);
		return jdbc.queryForList("select v.variant_id from product_variant v join product p using(product_id)"
				+criteria.whereClause()+orderClause("relevance",false)+" limit :candidateLimit",criteria.parameters(),Long.class);
	}

	/** Query text is not a hard filter. All structured filters and live commerce gates remain mandatory. */
	public List<ProductVariant> findEligibleCandidates(List<Long> ids, SearchRequest request) {
		if(ids.isEmpty())return List.of();
		var filtersOnly=SearchRequest.forCatalog("",request.filterValues(),"relevance",0,request.getPageSize());
		SearchCriteria criteria=buildSearchCriteria(filtersOnly);
		criteria.parameters().addValue("candidateIds",ids);
		var variants=jdbc.query(VARIANT_SELECT+criteria.whereClause()+" and v.variant_id in (:candidateIds) order by v.variant_id",
				criteria.parameters(),this::mapVariant);
		loadTechnicalSpecs(variants);return List.copyOf(variants);
	}

	public java.util.List<ProductVariant> findVariantsByIds(List<java.lang.Long> aVariantIds) {
		if (aVariantIds == null || aVariantIds.isEmpty()) {
			return List.of();
		}
		List<Long> orderedIds = aVariantIds.stream().filter(Objects::nonNull).distinct().toList();
		if (orderedIds.isEmpty()) {
			return List.of();
		}
		List<ProductVariant> rows = jdbc.query(VARIANT_SELECT
				+ " where v.variant_id in (:variantIds) and p.is_active and " + approvalPolicy.eligibilitySql("v"),
				Map.of("variantIds", orderedIds), this::mapVariant);
		loadTechnicalSpecs(rows);
		Map<Long, ProductVariant> byId = rows.stream().collect(Collectors.toMap(
				ProductVariant::getVariantId, Function.identity()));
		return orderedIds.stream().map(byId::get).filter(Objects::nonNull).toList();
	}

	public java.util.List<TechnicalSpec> findTechnicalSpecs(long aVariantId) {
		return jdbc.query("""
				select s.*,
				""" + verificationAttestationSql() + """
				 as verification_attested from technical_spec s where variant_id = :variantId
				order by upper(spec_key), technical_spec_id
				""", Map.of("variantId", aVariantId), this::mapTechnicalSpec);
	}

	public java.util.List<CompatibilityRule> findApprovedRules(long aPrimaryVariantId) {
		ProductVariant primary = findVariantById(aPrimaryVariantId);
		if (primary == null) {
			return List.of();
		}
		return jdbc.query("""
				select rule_id, is_approved, rule_type, rationale, verified_at, accessory_variant_id
				from compatibility_rule approved
				where approved.primary_variant_id = :primaryVariantId and approved.is_approved
				  and not exists (
				      select 1 from compatibility_rule rejected
				      where rejected.primary_variant_id = approved.primary_variant_id
				        and rejected.accessory_variant_id = approved.accessory_variant_id
				        and not rejected.is_approved
				  )
				order by approved.rule_id
				""", Map.of("primaryVariantId", aPrimaryVariantId), (rs, rowNumber) -> {
			ProductVariant accessory = findVariantById(rs.getLong("accessory_variant_id"));
			return accessory == null ? null : new CompatibilityRule(rs.getLong("rule_id"), true,
					rs.getString("rule_type"), rs.getString("rationale"), instant(rs, "verified_at"), primary, accessory);
		}).stream().filter(Objects::nonNull).toList();
	}

	public Product findProductDetails(long aProductId) {
		List<Product> products = jdbc.query(PRODUCT_SELECT
				+ " where p.product_id = :productId and p.is_active",
				Map.of("productId", aProductId), this::mapProduct);
		if (products.isEmpty()) {
			return null;
		}
		Product product = products.getFirst();
		List<ProductVariant> variants = jdbc.query(VARIANT_SELECT
				+ " where p.product_id = :productId and p.is_active and " + approvalPolicy.eligibilitySql("v") + " order by v.variant_id",
				Map.of("productId", aProductId), this::mapVariant);
		loadTechnicalSpecs(variants);
		if (variants.isEmpty()) return null;
		product.replaceVariants(variants);
		return product;
	}

	private ProductVariant mapVariant(ResultSet resultSet, int rowNumber) throws SQLException {
		return new ProductVariant(resultSet.getLong("variant_id"), resultSet.getString("sku"),
				resultSet.getString("variant_name"), resultSet.getBigDecimal("price"),
				resultSet.getBigDecimal("sale_price"), resultSet.getInt("warranty_months"),
				mapProduct(resultSet, rowNumber));
	}

	private Product mapProduct(ResultSet resultSet, int rowNumber) throws SQLException {
		return ProductJdbcMapper.map(resultSet);
	}
	private TechnicalSpec mapTechnicalSpec(ResultSet resultSet, int rowNumber) throws SQLException {
		return new TechnicalSpec(resultSet.getLong("technical_spec_id"), resultSet.getString("spec_key"),
				resultSet.getString("spec_value"), resultSet.getString("unit"), resultSet.getString("source"),
				instant(resultSet, "verified_at"), resultSet.getBoolean("verification_attested"));
	}

	static String verificationAttestationSql() {
		return """
				(coalesce(s.source,'') not in ('TECHZONE_TGDD_V1','TECHAPI_CC_BY_SA_V1','TECHZONE_FIXTURE_V1') or exists(
				 select 1 from technical_spec_verification a where a.technical_spec_id=s.technical_spec_id
				 and a.spec_key=s.spec_key and a.spec_value=s.spec_value and a.unit is not distinct from s.unit
				 and a.source=s.source and a.verified_at=s.verified_at))
				""";
	}

	private void loadTechnicalSpecs(Collection<ProductVariant> variants) {
		if (variants.isEmpty()) {
			return;
		}
		Map<Long, ProductVariant> byId = variants.stream().collect(Collectors.toMap(
				ProductVariant::getVariantId, Function.identity(), (first, ignored) -> first, LinkedHashMap::new));
		Map<Long, List<TechnicalSpec>> specsByVariant = new LinkedHashMap<>();
		jdbc.query("""
				select s.*,
				""" + verificationAttestationSql() + """
				 as verification_attested from technical_spec s where variant_id in (:variantIds)
				order by variant_id, upper(spec_key), technical_spec_id
				""", Map.of("variantIds", byId.keySet()), resultSet -> {
			long variantId = resultSet.getLong("variant_id");
			specsByVariant.computeIfAbsent(variantId, ignored -> new ArrayList<>())
					.add(mapTechnicalSpec(resultSet, 0));
		});
		byId.forEach((variantId, variant) -> variant.replaceTechnicalSpecs(
				specsByVariant.getOrDefault(variantId, List.of())));
	}

	private static String orderClause(String sortBy, boolean blankQuery) {
		return switch (sortBy) {
			case "price_asc" -> " order by coalesce(v.sale_price, v.price), v.variant_id";
			case "price_desc" -> " order by coalesce(v.sale_price, v.price) desc, v.variant_id";
			case "name_asc" -> " order by lower(p.product_name), lower(v.variant_name), v.variant_id";
			case "relevance" -> blankQuery
					? " order by lower(p.product_name), lower(v.variant_name), v.variant_id"
					: " order by case when lower(v.sku) = lower(:query) then 0 when lower(p.product_name) = lower(:query) then 1 else 2 end, lower(p.product_name), v.variant_id";
			default -> throw new IllegalArgumentException("unsupported sort: " + sortBy);
		};
	}

	private static BigDecimal decimal(String value, String field) {
		return SearchRequest.numericFilter(value, field);
	}

	private static java.time.Instant instant(ResultSet resultSet, String column) throws SQLException {
		Timestamp timestamp = UtcJdbc.getTimestamp(resultSet, column);
		return timestamp == null ? null : timestamp.toInstant();
	}

	private record SearchCriteria(String whereClause, MapSqlParameterSource parameters) {
	}
}
