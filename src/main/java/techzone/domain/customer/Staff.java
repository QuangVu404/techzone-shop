package techzone.domain.customer;

/**
 * An internal user. Employee code is unique. Staff with access to the console must have an active UserAccount and authorized roles.
 */
public class Staff extends User {
	private java.lang.String _employeeCode;
}