package techzone.infrastructure;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Calendar;
import java.util.TimeZone;

/** Canonical timestamp-without-time-zone columns contain UTC wall time. Never use the JVM zone. */
public final class UtcJdbc {
    private UtcJdbc() { }

    public static LocalDateTime timestamp(Instant value) {
        return value == null ? null : LocalDateTime.ofInstant(value, ZoneOffset.UTC);
    }

    public static Timestamp getTimestamp(ResultSet row, String column) throws SQLException {
        return row.getTimestamp(column, Calendar.getInstance(TimeZone.getTimeZone("UTC")));
    }

    public static Instant getInstant(ResultSet row, String column) throws SQLException {
        Timestamp timestamp=getTimestamp(row,column);
        return timestamp==null?null:timestamp.toInstant();
    }
}
