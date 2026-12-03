package techzone.infrastructure;

import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import java.time.Instant;
import techzone.domain.customer.Customer;

/**
 * Resolve the external subject through an ACTIVE UserAccount and return the associated Customer using its existing customer identifier.
 */
@Repository
public class CustomerRepository {
	private final TechZoneDatabase _techZoneDatabase;
	private final NamedParameterJdbcTemplate jdbc;

	public CustomerRepository(TechZoneDatabase techZoneDatabase) {
		_techZoneDatabase = techZoneDatabase;
		jdbc = new NamedParameterJdbcTemplate(techZoneDatabase.dataSource());
	}

	public Customer findByAuthSubject(java.lang.String aAuthSubject) {
		if (aAuthSubject == null || aAuthSubject.isBlank()) {
			return null;
		}
		List<Customer> customers = jdbc.query("""
				select u.user_id, u.email, u.phone_number, u.created_at, u.updated_at
				from user_account account
				join customer customer_row on customer_row.customer_id = account.user_id
				join app_user u on u.user_id = customer_row.customer_id
				where account.auth_subject = :subject and account.account_status = 'ACTIVE'
				""", Map.of("subject", aAuthSubject.trim()), (resultSet, rowNumber) -> {
			Timestamp createdAt = UtcJdbc.getTimestamp(resultSet, "created_at");
			Timestamp updatedAt = UtcJdbc.getTimestamp(resultSet, "updated_at");
			return new Customer(resultSet.getLong("user_id"), resultSet.getString("email"),
					resultSet.getString("phone_number"), createdAt.toInstant(), updatedAt.toInstant());
		});
		return customers.isEmpty() ? null : customers.getFirst();
	}

	/** First verified OIDC login. No password, role escalation or history/email rewrite. */
	@Transactional
	public Customer createForVerifiedSubject(String subject,String email) {
		jdbc.getJdbcTemplate().queryForObject("select pg_advisory_xact_lock(hashtextextended(?,1729))",Object.class,subject);
		Integer existing=jdbc.queryForObject("select count(*) from user_account where auth_subject=:subject",Map.of("subject",subject),Integer.class);
		if(existing!=null && existing>0)return findByAuthSubject(subject);
		long id=_techZoneDatabase.nextId();Instant now=Instant.now();
		var values=new java.util.HashMap<String,Object>();values.put("id",id);values.put("email",email);values.put("at",UtcJdbc.timestamp(now));values.put("subject",subject);
		jdbc.update("insert into app_user(user_id,email,created_at,updated_at) values(:id,:email,:at,:at)",values);
		jdbc.update("insert into user_account(user_id,auth_subject,account_status) values(:id,:subject,'ACTIVE')",values);
		jdbc.update("insert into customer(customer_id) values(:id)",values);
		jdbc.update("insert into user_account_role(user_id,role_code) values(:id,'CUSTOMER')",values);
		return findByAuthSubject(subject);
	}
}
