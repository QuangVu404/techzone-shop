package techzone.domain.customer;

/**
 * One persisted row for a Role granted to a UserAccount. The physical key is (user_id, role_code). Hydrate UserAccount.roles by selecting the rows for its userId.\n\nThe scalar userId and roleCode map the physical composite identifier. The database foreign key enforces the association to UserAccount.
 */
public class UserAccountRole {
	/**
	 * Part of the physical composite primary key through the identifying foreign key to UserAccount.
	 */
	private long _userId;
	private Role _roleCode;
	public UserAccount _account;
}