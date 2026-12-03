package techzone.presentation.controller;

import java.nio.file.Path;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class CatalogImageResourceConfiguration implements WebMvcConfigurer {
	private final String location;
	public CatalogImageResourceConfiguration(@Value("${techzone.catalog.images.root-dir:out/catalog-images}") String root) {
		String uri=Path.of(root).toAbsolutePath().normalize().toUri().toString();
		location=uri.endsWith("/")?uri:uri+"/";
	}
	@Override public void addResourceHandlers(ResourceHandlerRegistry registry) {
		registry.addResourceHandler("/catalog/licensed/**").addResourceLocations(location);
	}
}
