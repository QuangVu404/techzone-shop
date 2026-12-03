package techzone.infrastructure;

public interface CatalogIndexAdapter {
	IndexBuildResult rebuild(String indexKind) throws Exception;

	record IndexBuildResult(int documentCount, String contentHash, String note) {
		public IndexBuildResult(int documentCount,String contentHash) { this(documentCount,contentHash,null); }
	}
}
