package techzone.infrastructure;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.techzone.bootstrap.TechZoneApplication;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.*;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@SpringBootTest(classes=TechZoneApplication.class,properties={
    "techzone.recommendation.ranking-enabled=true",
    "techzone.search.vector.path=target/recommendation-ranking-it/vectors.json"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class RecommendationRankingIT {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired SemanticCatalogSnapshot snapshots;
    @Autowired JdbcTemplate jdbc;
    @Autowired @Qualifier("uc12RecommendationIndex") LocalTextVectorIndex index;
    @MockitoBean TextEmbeddingClient encoder;

    @Test void enabledRuntimeStartsRanksEligibleSetAndFallsBackWithoutEncoderTransaction() throws Exception {
        var model=new TextEmbeddingClient.Metadata(TextEmbeddingClient.MODEL,TextEmbeddingClient.REVISION,"a".repeat(64),384,TextEmbeddingClient.RECIPE);
        when(encoder.metadata()).thenReturn(model);
        when(encoder.encode(anyList(),anyBoolean())).thenAnswer(a->{
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            List<?> texts=a.getArgument(0);
            return new TextEmbeddingClient.Encoded(model,texts.stream().map(t->{double[] v=new double[384];v[0]=1;return v;}).toList());
        });
        Path folder=Path.of("target/recommendation-ranking-it");Files.createDirectories(folder);
        Path manifest=folder.resolve("manifest.jsonl");
        Files.writeString(manifest,String.join("\n",snapshots.capture().documents().stream().map(d->{try{return json.writeValueAsString(d);}catch(Exception e){throw new RuntimeException(e);}}).toList())+"\n");
        List<String> requests=new ArrayList<>();
        try {
            index.rebuild(manifest);
            var ranked=mvc.perform(get("/api/products/variants/3001/recommendations")).andExpect(status().isOk())
                .andExpect(jsonPath("$.strategy").value("RANKING"))
                .andExpect(jsonPath("$.modelVersion").value(org.hamcrest.Matchers.containsString(TextEmbeddingClient.REVISION)))
                .andExpect(jsonPath("$.items[0].variantId").value(3004)).andReturn();
            requests.add(json.readTree(ranked.getResponse().getContentAsString()).path("requestId").asText());
            when(encoder.encode(anyList(),eq(true))).thenThrow(new IllegalStateException("encoder offline"));
            var fallback=mvc.perform(get("/api/products/variants/3001/recommendations")).andExpect(status().isOk())
                .andExpect(jsonPath("$.strategy").value("RULES_FALLBACK"))
                .andExpect(jsonPath("$.modelVersion").isEmpty())
                .andExpect(jsonPath("$.items[0].variantId").value(3004)).andReturn();
            requests.add(json.readTree(fallback.getResponse().getContentAsString()).path("requestId").asText());
        } finally {
            for(String id:requests)jdbc.update("delete from recommendation_list where request_id=?",id);
            Files.deleteIfExists(manifest);Files.deleteIfExists(folder.resolve("vectors.json"));
        }
    }
}
