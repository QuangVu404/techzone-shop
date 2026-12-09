package techzone.domain.customer;

import java.time.Instant;
import java.util.Objects;

/**
 * An internal user. Employee code is unique. Staff with access to the console must have an active UserAccount and authorized roles.
 */
public class Staff extends User {
	private java.lang.String _employeeCode;

	public Staff() {
	}

	public Staff(long staffId, String email, String phoneNumber, Instant createdAt, Instant updatedAt,
			String employeeCode) {
		super(staffId, email, phoneNumber, createdAt, updatedAt);
		if (employeeCode == null || employeeCode.trim().isEmpty()) {
			throw new IllegalArgumentException("employeeCode must not be blank");
		}
		_employeeCode = employeeCode.trim();
	}

	public long getStaffId() {
		return getUserId();
	}

	public String getEmployeeCode() {
		return _employeeCode;
	}
}