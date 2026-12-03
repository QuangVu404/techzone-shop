package techzone.application.service;

import java.time.Instant;

public record CatalogIndexRefreshResult(long refreshId, String indexKind, String status,
		int documentCount, String contentHash, Instant requestedAt, Instant completedAt,
		String errorMessage, String note) {
	public CatalogIndexRefreshResult(long refreshId,String indexKind,String status,int documentCount,String contentHash,
			Instant requestedAt,Instant completedAt,String errorMessage) {
		this(refreshId,indexKind,status,documentCount,contentHash,requestedAt,completedAt,errorMessage,null);
	}
}
