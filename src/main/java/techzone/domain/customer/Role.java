package techzone.domain.customer;

/**
 * Role grants belong to UserAccount. SYSTEM_ADMIN is an internal Staff account role.
 */
public enum Role {
	CUSTOMER, 
	SALES_STAFF, 
	WAREHOUSE_STAFF, 
	TECHNICIAN, 
	STORE_MANAGER, 
	SYSTEM_ADMIN;
}