package techzone.infrastructure;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import com.fasterxml.jackson.databind.*;
import com.techzone.bootstrap.TechZoneApplication;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.*;

@SpringBootTest(classes=TechZoneApplication.class,properties={"techzone.search.semantic.enabled=true","techzone.search.candidate-limit=10"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class HybridSearchIT {
	@Test void rejectsBothNumericBoundsBeforeHybridRetrieval() throws Exception {
		for(String key:List.of("minPrice","maxPrice")) for(String value:List.of("1e131073","1e-16384","0.001","1e17"))
			mvc.perform(get("/api/products").param("query","Atlas").param(key,value)).andExpect(status().isBadRequest());
		verifyNoInteractions(vector);
	}
    @MockitoBean(name="uc01TextIndex") LocalTextVectorIndex vector;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired TechZoneDatabase database;
    @Autowired PlatformTransactionManager manager;
    JsonNode search(String query,String... pairs) throws Exception {
        var request=get("/api/products").param("query",query);
        for(int i=0;i<pairs.length;i+=2)request.param(pairs[i],pairs[i+1]);
        return json.readTree(mvc.perform(request).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }
    List<Long> ids(JsonNode n) {List<Long> ids=new ArrayList<>();n.path("items").forEach(x->ids.add(x.path("variantId").asLong()));return ids;}

    @Test void exactSkuIsFirstEvenWhenSemanticRankDisagreesAndTotalIsUnknown() throws Exception {
        when(vector.nearest("TZ-ATLAS-16-512",10)).thenReturn(List.of(3003L,3002L,3001L));
        var response=search("TZ-ATLAS-16-512","size","1");
        assertThat(ids(response)).containsExactly(3001L);assertThat(response.path("total").isNull()).isTrue();
        var next=search("TZ-ATLAS-16-512","size","1","page","1");
        assertThat(ids(next)).containsExactly(3003L);
    }
    @Test void allHardFiltersApplyToSemanticCandidatesBeforePaging() throws Exception {
        when(vector.nearest("máy tính cho công việc",10)).thenReturn(List.of(3003L,3001L,3002L,999999L));
        assertThat(ids(search("máy tính cho công việc","category","Computer","brand","TechZone","ramMin","16GB","storageMin","1TB",
                "minPrice","25000000","maxPrice","30000000","inStock","true","spec","CPU=Intel Core Ultra 7","size","1"))).containsExactly(3002L);
        assertThat(ids(search("máy tính cho công việc","maxPrice","0"))).isEmpty();
        assertThat(ids(search("máy tính cho công việc","ramMin","128GB"))).isEmpty();
    }
    @Test void liveHiddenAndCommerciallyBlockedVariantsNeverEscapeCandidateRevalidation() {
        new TransactionTemplate(manager).execute(tx->{
            try {
                long batch=database.nextId();
                jdbc.update("insert into catalog_import_batch(batch_id,source_key,source_location,content_hash,collected_at,previewed_at,batch_status,item_count,add_count,update_count,skip_count,review_count,normalization_version) values (?,'GATE_PROBE','local',?,now(),now(),'PREVIEWED',0,0,0,0,0,'8B2')",batch,"c".repeat(64));
                jdbc.update("insert into catalog_commercial_decision(variant_id,decision,sellable,batch_id,approval_payload) values (3001,'REVIEW',false,?,'{}')",batch);
                jdbc.update("update product set is_active=false where product_id=2002");
                when(vector.nearest("laptop",10)).thenReturn(List.of(3001L,3003L,3002L));
                assertThat(ids(search("laptop"))).containsExactly(3002L);
                assertThat(jdbc.queryForObject("select count(*) from technical_spec where verified_at is not null",Integer.class)).isPositive();
            } catch(Exception e) {throw new IllegalStateException(e);}
            finally {tx.setRollbackOnly();}
            return null;
        });
    }
    @Test void staleMissingCorruptOrTimedOutIndexFallsBackWithExactBaselineCountAndFilters() throws Exception {
        for(String cause:List.of("stale","missing","corrupt","timeout")) {
            doThrow(new IllegalStateException(cause)).when(vector).nearest("Atlas",10);
            var response=search("Atlas","ramMin","32GB","size","1");
            assertThat(ids(response)).containsExactly(3002L);assertThat(response.path("total").asLong()).isEqualTo(1);
        }
    }
    @Test void encoderRunsOutsideDatabaseTransactionAndRevalidationUsesItsLaterState() throws Exception {
        when(vector.nearest("Atlas",10)).thenAnswer(call->{
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            jdbc.update("update product set is_active=false where product_id=2001");return List.of(3001L,3002L);
        });
        try {assertThat(ids(search("Atlas"))).isEmpty();}
        finally {jdbc.update("update product set is_active=true where product_id=2001");}
    }
    @Test void nonRelevanceSortUsesBaselineAndNeverReadsVectorIndex() throws Exception {
        var response=search("Atlas","sort","price_desc");
        assertThat(ids(response)).containsExactly(3002L,3001L);assertThat(response.path("total").asLong()).isEqualTo(2);
        verifyNoInteractions(vector);
    }
}
