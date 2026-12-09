package techzone.domain.customer;

import java.time.Instant;
import java.util.Vector;
import techzone.domain.customer.Address;

/**
 * Concrete purchasing profile with inherited userId. UC-04 requires an ACTIVE UserAccount. Customer owns its address book and can select at most one default. It addresses each entry by addressId. Orders and the reusable cart reference this Customer.\n\nSet the default address under a lock on this customer, clearing the previous default in the same transaction.
 */
public class Customer extends User {
	public Vector<Address> _addresses = new Vector<Address>();

	public Customer() {
	}

	public Customer(long customerId, String email, String phoneNumber, Instant createdAt, Instant updatedAt) {
		super(customerId, email, phoneNumber, createdAt, updatedAt);
	}

	/**
	 * Returns inherited userId to preserve the customer identity contract.
	 */
	public long getCustomerId() {
		return getUserId();
	}

	/** FR12 email confirmation is a precondition for a new checkout, not for replay. */
	public String requireConfirmationEmail() {
		if (!isValidConfirmationEmail(getEmail()))
			throw new IllegalArgumentException("A valid confirmation email is required on the customer profile before checkout");
		return getEmail();
	}

	/** Bounded ASCII mailbox policy; no DNS/network lookup and no profile normalization. */
	public static boolean isValidConfirmationEmail(String value) {
		if (value == null || value.length() > 254) return false;
		String[] parts = value.split("@", -1);
		if (parts.length != 2 || parts[0].isEmpty() || parts[0].length() > 64
				|| parts[0].startsWith(".") || parts[0].endsWith(".") || parts[0].contains("..")
				|| !parts[0].matches("[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+")) return false;
		String[] labels = parts[1].split("\\.", -1);
		if (labels.length < 2) return false;
		for (String label : labels)
			if (!label.matches("[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?")) return false;
		return true;
	}

	public java.util.List<Address> getAddresses() {
		return java.util.List.copyOf(_addresses);
	}

	public Address getDefaultAddress() {
		return _addresses.stream().filter(Address::isDefault).findFirst().orElse(null);
	}

	/**
	 * Add a valid new address with a unique ID to this customer and return its addressId. Select a default through setDefaultAddress.
	 */
	public long addAddress(Address aAddress) {
		Address address = java.util.Objects.requireNonNull(aAddress, "address");
		long assignedId = address.getAddressId() > 0 ? address.getAddressId() : nextAddressId();
		if (findAddress(assignedId) != null) {
			throw new IllegalArgumentException("Duplicate addressId: " + assignedId);
		}
		if (address.isDefault()) {
			clearDefaultAddress();
		}
		address.attachTo(this, assignedId);
		_addresses.add(address);
		return assignedId;
	}

	/**
	 * Resolve the owned address by ID. Validate and copy label and postal fields together, preserving the original addressId and default status.
	 */
	public void updateAddress(long aAddressId, Address aAddress) {
		Address updated = java.util.Objects.requireNonNull(aAddress, "address");
		Address existing = requireOwnedAddress(aAddressId);
		existing.update(updated.getLabel(), updated.getAddressLine(), updated.getWard(),
				updated.getDistrict(), updated.getProvinceOrCity(), updated.getPostalCode(),
				updated.getCountryCode());
	}

	public void removeAddress(long aAddressId) {
		Address existing = requireOwnedAddress(aAddressId);
		_addresses.remove(existing);
	}

	public void setDefaultAddress(long aAddressId) {
		Address target = requireOwnedAddress(aAddressId);
		clearDefaultAddress();
		target.markDefault(true);
	}

	private Address findAddress(long addressId) {
		return _addresses.stream().filter(address -> address.getAddressId() == addressId)
				.findFirst().orElse(null);
	}

	private Address requireOwnedAddress(long addressId) {
		Address existing = findAddress(addressId);
		if (existing == null) {
			throw new IllegalArgumentException("Address not found for customer: " + addressId);
		}
		return existing;
	}

	private void clearDefaultAddress() {
		for (Address address : _addresses) {
			address.markDefault(false);
		}
	}

	private long nextAddressId() {
		return _addresses.stream().mapToLong(Address::getAddressId).max().orElse(0L) + 1L;
	}
}
