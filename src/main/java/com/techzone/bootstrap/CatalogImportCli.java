package com.techzone.bootstrap;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Environment;
import techzone.application.service.CatalogApprovalManifest;
import techzone.application.service.CatalogImportPreview;
import techzone.application.service.CatalogImportResult;
import techzone.application.service.CatalogImportUseCase;
import techzone.application.service.CatalogIndexRefreshResult;
import techzone.application.service.CatalogIndexRefreshService;

public final class CatalogImportCli {
	private CatalogImportCli() {
	}

	public static void main(String[] args) throws Exception {
		try (ConfigurableApplicationContext context = new SpringApplicationBuilder(TechZoneApplication.class)
				.profiles("catalog-cli").web(WebApplicationType.NONE).run(args)) {
			Environment environment = context.getEnvironment();
			ObjectMapper objectMapper = context.getBean(ObjectMapper.class);
			String command = required(environment, "techzone.catalog.command").toLowerCase(java.util.Locale.ROOT);
			Object output = switch (command) {
				case "preview" -> preview(context, environment);
				case "import" -> importCatalog(context, environment);
				case "approve-commerce" -> approveCommerce(context, environment);
				case "verify-spec" -> verifySpec(context, environment);
				case "quality-report" -> context.getBean(techzone.application.service.CatalogQualityReportService.class).report(
						required(environment,"techzone.catalog.source-key"),required(environment,"techzone.catalog.source-location"));
				case "import-licensed-images" -> context.getBean(techzone.application.service.LicensedCatalogImageImportService.class)
						.importManifest(required(environment,"techzone.catalog.image-manifest"));
				case "refresh-index" -> refreshIndex(context, environment);
				case "build-text-vectors" -> {
					var refreshed=refreshText(context);
					if(!"SUCCEEDED".equals(refreshed.status()))throw new IllegalStateException("TEXT refresh failed; vectors were not published");
					yield context.getBean("uc01TextIndex",techzone.infrastructure.LocalTextVectorIndex.class).rebuild(
							java.nio.file.Path.of(environment.getProperty("techzone.catalog.index.output-dir","out/catalog-index"),"text-index.jsonl"));
				}
				case "build-image-vectors" -> {
					var refreshed=context.getBean(CatalogIndexRefreshService.class).refresh("IMAGE").getFirst();
					if(!"SUCCEEDED".equals(refreshed.status()))throw new IllegalStateException("IMAGE refresh failed; vectors not published");
					yield context.getBean(techzone.infrastructure.LocalImageVectorIndex.class).rebuild(java.nio.file.Path.of(
							environment.getProperty("techzone.catalog.index.output-dir","out/catalog-index"),"image-index.jsonl"));
				}
				case "check-text-vectors" -> context.getBean("uc01TextIndex",techzone.infrastructure.LocalTextVectorIndex.class).verifyCurrent();
				case "check-image-vectors" -> context.getBean(techzone.infrastructure.LocalImageVectorIndex.class).verifyCurrent();
				default -> throw new IllegalArgumentException(
						"Unsupported catalog command: use preview, import, approve-commerce, verify-spec, quality-report, import-licensed-images, refresh-index, build-text-vectors or build-image-vectors");
			};
			System.out.println(objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(output));
			if (output instanceof List<?> results && results.stream()
					.anyMatch(result -> result instanceof CatalogIndexRefreshResult refresh
							&& "FAILED".equals(refresh.status()))) {
				throw new IllegalStateException("One or more index refresh operations failed; retry from the saved catalog");
			}
		}
	}

	private static CatalogIndexRefreshResult refreshText(ConfigurableApplicationContext context) {
		return context.getBean(CatalogIndexRefreshService.class).refresh("TEXT").getFirst();
	}

	private static CatalogImportPreview preview(ConfigurableApplicationContext context, Environment environment) {
		return context.getBean(CatalogImportUseCase.class).preview(
				required(environment, "techzone.catalog.source-key"),
				required(environment, "techzone.catalog.source-location"));
	}

	private static CatalogImportResult importCatalog(ConfigurableApplicationContext context,
			Environment environment) {
		CatalogImportUseCase useCase = context.getBean(CatalogImportUseCase.class);
		CatalogImportPreview preview = preview(context, environment);
		CatalogApprovalManifest approval = useCase.loadApproval(
				required(environment, "techzone.catalog.approval-location"));
		return useCase.importApproved(preview.batchId(), approval);
	}

	private static List<CatalogIndexRefreshResult> refreshIndex(ConfigurableApplicationContext context,
			Environment environment) {
		return context.getBean(CatalogIndexRefreshService.class).refresh(
				environment.getProperty("techzone.catalog.index-kind", "ALL"));
	}

	private static int approveCommerce(ConfigurableApplicationContext context, Environment environment) {
		CatalogImportUseCase useCase = context.getBean(CatalogImportUseCase.class);
		return useCase.approveCommerce(Long.parseLong(required(environment, "techzone.catalog.batch-id")),
				useCase.loadApproval(required(environment, "techzone.catalog.approval-location")));
	}

	private static String verifySpec(ConfigurableApplicationContext context, Environment environment) {
		context.getBean(techzone.application.service.TechnicalSpecVerificationService.class).verify(
				Long.parseLong(required(environment, "techzone.catalog.spec-id")),
				required(environment, "techzone.catalog.expected-value"),
				environment.getProperty("techzone.catalog.expected-unit"),
				required(environment, "techzone.catalog.reviewer"), required(environment, "techzone.catalog.evidence"));
		return "VERIFIED";
	}

	private static String required(Environment environment, String property) {
		String value = environment.getProperty(property);
		if (value == null || value.isBlank()) {
			throw new IllegalArgumentException("Missing --" + property + " property");
		}
		return value.trim();
	}
}
