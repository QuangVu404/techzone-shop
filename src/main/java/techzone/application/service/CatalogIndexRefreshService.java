package techzone.application.service;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Service;
import techzone.infrastructure.CatalogImportRepository;
import techzone.infrastructure.CatalogIndexAdapter;

@Service
public class CatalogIndexRefreshService {
	private final CatalogImportRepository repository;
	private final CatalogIndexAdapter adapter;

	public CatalogIndexRefreshService(CatalogImportRepository repository, CatalogIndexAdapter adapter) {
		this.repository = repository;
		this.adapter = adapter;
	}

	public List<CatalogIndexRefreshResult> refresh(String requestedKind) {
		String kind = requestedKind == null ? "ALL" : requestedKind.trim().toUpperCase(Locale.ROOT);
		return switch (kind) {
			case "ALL" -> List.of(refreshOne("TEXT"), refreshOne("IMAGE"));
			case "TEXT", "IMAGE" -> List.of(refreshOne(kind));
			default -> throw new IllegalArgumentException("index kind must be TEXT, IMAGE or ALL");
		};
	}

	private CatalogIndexRefreshResult refreshOne(String kind) {
		Instant requestedAt = Instant.now();
		long refreshId = repository.startIndexRefresh(kind, requestedAt);
		try {
			CatalogIndexAdapter.IndexBuildResult result = adapter.rebuild(kind);
			return repository.finishIndexRefresh(refreshId, kind, requestedAt,
					result.documentCount(), result.contentHash(), result.note());
		} catch (Exception exception) {
			return repository.failIndexRefresh(refreshId, kind, requestedAt, exception);
		}
	}
}
