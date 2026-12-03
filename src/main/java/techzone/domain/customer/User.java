package techzone.domain.customer;

import java.time.Instant;
import java.util.Objects;

/**
 * Shared identity and contact profile. The inherited identifier preserves existing customer IDs. Each User has a profile FullName whose values are updated together. Checkout uses a separate name row for the recipient snapshot.
 */
public abstract class User {
	private long _userId;
	private java.lang.String _email;
	private java.lang.String _phoneNumber;
	private Instant _createdAt;
	private Instant _updatedAt;
	public UserAccount _account;
	public FullName _name;

	protected User() {
	}

	protected User(long userId, String email, String phoneNumber, Instant createdAt, Instant updatedAt) {
		if (userId <= 0) {
			throw new IllegalArgumentException("userId must be positive");
		}
		_userId = userId;
		_email = email;
		_phoneNumber = phoneNumber;
		_createdAt = Objects.requireNonNull(createdAt, "createdAt");
		_updatedAt = Objects.requireNonNull(updatedAt, "updatedAt");
	}

	protected long getUserId() {
		return _userId;
	}

	public String getEmail() {
		return _email;
	}

	public String getPhoneNumber() {
		return _phoneNumber;
	}

	public Instant getCreatedAt() {
		return _createdAt;
	}

	public Instant getUpdatedAt() {
		return _updatedAt;
	}

	/**
	 * Validate the name and contact fields together. Replace the profile-owned name and update updatedAt in one transaction. Retire only the old profile name row.
	 */
	public void updateContact(FullName aName, java.lang.String aEmail, java.lang.String aPhoneNumber, Instant aAt) {
		throw new UnsupportedOperationException();
	}
}
