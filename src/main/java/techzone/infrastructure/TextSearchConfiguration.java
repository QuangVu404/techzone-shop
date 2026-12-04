package techzone.infrastructure;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Path;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

@Configuration
public class TextSearchConfiguration {
    // Qualified UC01 bean must not silently satisfy UC12's separately configured VectorIndex.
    @Bean(name="uc01TextIndex",defaultCandidate=false)
    LocalTextVectorIndex textIndex(TextEmbeddingClient encoder,SemanticCatalogSnapshot snapshots,ObjectMapper json,
            @Value("${techzone.search.vector.path:${techzone.catalog.index.output-dir:out/catalog-index}/text-vectors.json}") String path,
            @Value("${techzone.search.vector.min-cosine:0.82}") double minCosine,
            @Value("${techzone.search.vector.max-age-hours:24}") long hours) {
        return new LocalTextVectorIndex(encoder,snapshots,json,Path.of(path),minCosine,Duration.ofHours(hours));
    }

    /** Separate UC12 reader over the validated E5 artifact; caller supplies every allowed candidate. */
    @Bean(name="uc12RecommendationIndex",defaultCandidate=false)
    @ConditionalOnProperty(name="techzone.recommendation.ranking-enabled",havingValue="true")
    LocalTextVectorIndex recommendationIndex(TextEmbeddingClient encoder,SemanticCatalogSnapshot snapshots,ObjectMapper json,
            @Value("${techzone.search.vector.path:${techzone.catalog.index.output-dir:out/catalog-index}/text-vectors.json}") String path,
            @Value("${techzone.search.vector.max-age-hours:24}") long hours) {
        return new LocalTextVectorIndex(encoder,snapshots,json,Path.of(path),-1,Duration.ofHours(hours));
    }
}
