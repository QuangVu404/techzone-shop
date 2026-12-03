package techzone.infrastructure;

import java.sql.Connection;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class TechZoneDatabase {
	private final DataSource dataSource;
	private final JdbcTemplate jdbcTemplate;

	public TechZoneDatabase(DataSource dataSource) {
		this.dataSource = dataSource;
		this.jdbcTemplate = new JdbcTemplate(dataSource);
	}

	public Connection openConnection() {
		try {
			return dataSource.getConnection();
		} catch (SQLException exception) {
			throw new CannotGetJdbcConnectionException("Could not open the TechZone PostgreSQL connection", exception);
		}
	}

	/**
	 * Allocate a new independent identifier through PostgreSQL nextval on techzone_id_seq. For joined child tables reuse the parent identifier.
	 */
	public long nextId() {
		Long id = jdbcTemplate.queryForObject("select nextval('techzone_id_seq')", Long.class);
		if (id == null) {
			throw new IllegalStateException("techzone_id_seq returned no identifier");
		}
		return id;
	}

	DataSource dataSource() {
		return dataSource;
	}
}
