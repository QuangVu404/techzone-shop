package techzone.infrastructure;

public class CatalogSourceFormatException extends RuntimeException {
	public CatalogSourceFormatException(String message) {
		super(message);
	}

	public CatalogSourceFormatException(String message, Throwable cause) {
		super(message, cause);
	}
}
