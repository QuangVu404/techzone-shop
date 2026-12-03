package techzone.infrastructure;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Component;

@Component
public class CatalogImageValidator {
	private final ResourceLoader resourceLoader;

	public CatalogImageValidator(ResourceLoader resourceLoader) {
		this.resourceLoader = resourceLoader;
	}

	public String normalize(String rawUrl) {
		if (rawUrl == null || rawUrl.isBlank()) {
			throw new IllegalArgumentException("image URL is blank");
		}
		String url = rawUrl.trim();
		if (url.startsWith("/")) {
			if (url.startsWith("//") || url.contains("\\") || url.contains("..") || url.contains("%")) {
				throw new IllegalArgumentException("Invalid local image path");
			}
			if (!resourceLoader.getResource("classpath:/static" + url).exists()) {
				throw new IllegalArgumentException("local catalog image does not exist: " + url);
			}
			return url;
		}
		return normalizeReference(url);
	}

	public String normalizeReference(String rawUrl) {
		if (rawUrl == null || rawUrl.isBlank()) throw new IllegalArgumentException("Source/license URL is required");
		String url=rawUrl.trim();
		try {
			URI uri = new URI(url).normalize();
			String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
			if (!(scheme.equals("https") || scheme.equals("http")) || uri.getHost() == null
					|| uri.getUserInfo()!=null || uri.getFragment()!=null) {
				throw new IllegalArgumentException("image URL must be local, HTTP or HTTPS: " + url);
			}
			return uri.toASCIIString();
		} catch (URISyntaxException exception) {
			throw new IllegalArgumentException("invalid image URL: " + url, exception);
		}
	}
}
