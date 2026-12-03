package techzone.infrastructure;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.fasterxml.jackson.databind.*;
import com.techzone.bootstrap.TechZoneApplication;
import java.util.*;
import java.nio.file.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@SpringBootTest(classes=TechZoneApplication.class,properties={"techzone.image.enabled=true","techzone.image.temp-dir=target/image-api-temp"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ImageSearchIT {
	@Test void imageRejectsUnrepresentableMinAndMaxBeforeEncoding() throws Exception {
		for(String key:List.of("minPrice","maxPrice")) for(String value:List.of("1e131073","1e-16384","0.001","1e17"))
			mvc.perform(multipart(route).file(image()).param(key,value)).andExpect(status().isBadRequest());
		verifyNoInteractions(index);
	}
    @MockitoBean ImageVectorIndex index;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired org.springframework.transaction.PlatformTransactionManager manager;
    String route="/api/products/search/image";
    MockMultipartFile image() throws Exception {return new MockMultipartFile("image","../../fake.exe","application/x-executable",Files.readAllBytes(Path.of("src/test/resources/catalog-images/techzone-device.png")));}
    ImageVectorIndex.Match match(long product,Long... variants) {return new ImageVectorIndex.Match(product,List.of(variants),.9,"/catalog/licensed/"+"a".repeat(64)+".png","a".repeat(64),Map.of("attribution","CC0 test artwork"));}
    ImageVectorIndex.Candidates candidates() {return new ImageVectorIndex.Candidates("b".repeat(64),List.of(match(2002,3003L),match(2001,3001L,3002L)));}
    void empty() throws Exception {try(var files=Files.list(Path.of("target/image-api-temp"))) {assertThat(files).isEmpty();}}
    @Test void publicImagePostReturnsGroupedVariantsWithUnknownTotalAndNoConfigurationClaim() throws Exception {
        when(index.nearest(any(),anyInt())).thenAnswer(a->{assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();return candidates();});
        mvc.perform(multipart(route).file(image())).andExpect(status().isOk()).andExpect(jsonPath("$.matchBasis").value("VISUALLY_SIMILAR_PRODUCTS"))
                .andExpect(jsonPath("$.total").isEmpty()).andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].productId").value(2001)).andExpect(jsonPath("$.items[0].variants.length()").value(2))
                .andExpect(jsonPath("$.items[0].configurationEvidence").value(false)).andExpect(jsonPath("$.items[0].imageCredit.attribution").value("CC0 test artwork"));empty();
    }
    @Test void everyHardFilterAppliesBeforeProductGroupingSortAndPaging() throws Exception {
        when(index.nearest(any(),anyInt())).thenReturn(candidates());
        mvc.perform(multipart(route).file(image()).param("category","Computer").param("brand","TechZone").param("ramMin","32GB").param("storageMin","1TB")
                .param("inStock","true").param("minPrice","25000000").param("maxPrice","30000000").param("spec","CPU=Intel Core Ultra 7").param("size","1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1)).andExpect(jsonPath("$.items[0].variants.length()").value(1)).andExpect(jsonPath("$.items[0].variants[0].variantId").value(3002));
        mvc.perform(multipart(route).file(image()).param("maxPrice","0")).andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(0));
        mvc.perform(multipart(route).file(image()).param("page","1").param("size","1")).andExpect(status().isOk()).andExpect(jsonPath("$.items[0].productId").value(2002));
        mvc.perform(multipart(route).file(image()).param("sort","price_asc")).andExpect(status().isOk()).andExpect(jsonPath("$.items[0].productId").value(2002));
    }
    @Test void filtersAreValidatedBeforeAnyIndexCall() throws Exception {
        for(var param:Map.of("ramMin","unknown","minPrice","-1","spec","bad-format","size","0").entrySet())
            mvc.perform(multipart(route).file(image()).param(param.getKey(),param.getValue())).andExpect(status().isBadRequest());
        verifyNoInteractions(index);
    }
    @Test void liveHiddenProductIsExcludedEvenIfIndexStillReturnsItsIds() throws Exception {
        when(index.nearest(any(),anyInt())).thenReturn(candidates());
        jdbc.update("update product set is_active=false where product_id=2001");
        try {mvc.perform(multipart(route).file(image())).andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1)).andExpect(jsonPath("$.items[0].productId").value(2002));}
        finally {jdbc.update("update product set is_active=true where product_id=2001");}
    }
    @Test void commercialGateAppliesPerSkuWithoutRemovingItsEligibleSibling() {
        when(index.nearest(any(),anyInt())).thenReturn(candidates());
        new org.springframework.transaction.support.TransactionTemplate(manager).execute(tx->{
            try {
                long batch=jdbc.queryForObject("select nextval('techzone_id_seq')",Long.class);
                jdbc.update("insert into catalog_import_batch(batch_id,source_key,source_location,content_hash,collected_at,previewed_at,batch_status,item_count,add_count,update_count,skip_count,review_count,normalization_version) values (?,'IMAGE_GATE_TEST','local',?,now(),now(),'PREVIEWED',0,0,0,0,0,'8B2')",batch,"e".repeat(64));
                jdbc.update("insert into catalog_commercial_decision(variant_id,decision,sellable,batch_id,approval_payload) values(3001,'REVIEW',false,?,'{}')",batch);
                mvc.perform(multipart(route).file(image()).param("category","Computer")).andExpect(status().isOk()).andExpect(jsonPath("$.items[0].variants.length()").value(1)).andExpect(jsonPath("$.items[0].variants[0].variantId").value(3002));
            } catch(Exception e) {throw new IllegalStateException(e);}
            finally {tx.setRollbackOnly();}
            return null;
        });
    }
    @Test void noMatchAndUnavailableAreDifferentAndBothCleanStaging() throws Exception {
        when(index.nearest(any(),anyInt())).thenReturn(new ImageVectorIndex.Candidates("b".repeat(64),List.of()));
        mvc.perform(multipart(route).file(image())).andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(0));empty();
        doThrow(new ImageEncoder.Failure(ImageEncoder.Code.IMAGE_SEARCH_UNAVAILABLE)).when(index).nearest(any(),anyInt());
        mvc.perform(multipart(route).file(image())).andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.textInputAvailable").value(true));empty();
        mvc.perform(get("/api/products").param("query","Atlas")).andExpect(status().isOk());
    }
    @Test void missingEmptyDisguisedCorruptAndUnrelatedPostKeepCorrectStatuses() throws Exception {
        mvc.perform(multipart(route)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("MISSING_IMAGE"));
        mvc.perform(multipart(route).file(new MockMultipartFile("image",new byte[0]))).andExpect(status().isUnprocessableEntity());
        mvc.perform(multipart(route).file(new MockMultipartFile("image","fake.jpg","image/jpeg","<script/>".getBytes()))).andExpect(status().isUnsupportedMediaType());
        mvc.perform(multipart(route).file(new MockMultipartFile("image",new byte[]{(byte)255,(byte)216,(byte)255,0}))).andExpect(status().isUnprocessableEntity());
        mvc.perform(post("/api/products/search/other")).andExpect(status().isUnauthorized());verifyNoInteractions(index);empty();
    }
}
