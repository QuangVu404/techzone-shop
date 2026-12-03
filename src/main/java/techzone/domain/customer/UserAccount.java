package techzone.domain.customer;

import java.util.Vector;

/**
 * One account per user at most. The authentication subject is unique within the configured identity provider. Only ACTIVE accounts can authenticate for TechZone. Role grants and revocations require an authorized administrator.\n\nPersistence. userId is the shared primary key and roles are hydrated from roleRows; Role codes are stored in user_account_role.\n\nThe scalar userId is the only ORM identifier. The database foreign key enforces the shared User identity. Resolve the User and role rows by userId in the persistence adapter.
 */
public class UserAccount {
	private java.lang.String _authSubject;
	private AccountStatus _accountStatus;
	/**
	 * Role values granted to the account. Duplicate grants have no effect.
	 */
	private java.util.Vector<Role> _roles;
	/**
	 * Shared primary key. Use the owning User userId.
	 */
	private long _userId;
	public User _user;
	public Vector<UserAccountRole> _roleRows = new Vector<UserAccountRole>();

	public boolean hasRole(Role aRole) {
		throw new UnsupportedOperationException();
	}

	public void grantRole(Role aRole) {
		throw new UnsupportedOperationException();
	}

	public void revokeRole(Role aRole) {
		throw new UnsupportedOperationException();
	}
}