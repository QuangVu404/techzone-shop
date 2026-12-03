package techzone.infrastructure;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.techzone.bootstrap.TechZoneApplication;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import techzone.application.service.*;

@SpringBootTest(classes=TechZoneApplication.class,properties={"techzone.catalog.images.root-dir=target/image-vector-it-assets","techzone.catalog.index.output-dir=target/image-vector-it-manifests","techzone.image.vector.path=target/image-vector-it.json"})
@ActiveProfiles("test")
class ImageIndexPersistenceIT {
    @MockitoBean ImageEncoder encoder;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired LicensedCatalogImageImportService rights;
    @Autowired FileCatalogIndexAdapter manifest;
    @Autowired LocalImageVectorIndex index;
    @TempDir Path output;
    ImageEncoder.Metadata model=new ImageEncoder.Metadata(LocalSiglipImageEncoder.MODEL,LocalSiglipImageEncoder.REVISION,"c".repeat(64),LocalSiglipImageEncoder.RECIPE,768);
    @BeforeEach void setup() throws Exception {
        jdbc.update("delete from catalog_image_asset where source_key='IMAGE_VECTOR_IT'");
        jdbc.update("insert into user_account_role(user_id,role_code) values(1001,'STORE_MANAGER') on conflict do nothing");
        String hash=TechZoneFixtureFeedSource.sha256(Files.readAllBytes(Path.of("src/test/resources/catalog-images/techzone-device.png")));
        var image=new LicensedCatalogImageManifest.Image("fixture", "classpath:catalog-images/techzone-device.png",hash,"https://example.test/original-art","CC0-1.0","https://creativecommons.org/publicdomain/zero/1.0/","TechZone original CC0 geometry fixture","src/test/resources/catalog-images/LICENSE.md",List.of(new LicensedCatalogImageManifest.Binding("TZ-ATLAS-16-512","PRODUCT")));
        var data=new LicensedCatalogImageManifest("1","IMAGE_VECTOR_IT",Instant.parse("2026-11-22T00:00:00Z"),"SYNTHETIC_TEST","demo-customer-active",Instant.now().minusSeconds(1),List.of(image));
        Path file=output.resolve("rights.json");json.writeValue(file.toFile(),data);rights.importManifest(file.toUri().toString());
        double[] vector=new double[768];vector[0]=1;
        when(encoder.metadata()).thenReturn(model);when(encoder.encode(any())).thenAnswer(a->{assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();return new ImageEncoder.Encoded(model,vector);});
        manifest.rebuild("IMAGE");index.rebuild(Path.of("target/image-vector-it-manifests/image-index.jsonl"));
    }
    @AfterEach void cleanup() {
        jdbc.update("update product set is_active=true where product_id=2001");
        jdbc.update("delete from catalog_image_asset where source_key='IMAGE_VECTOR_IT'");
        jdbc.update("delete from user_account_role where user_id=1001 and role_code='STORE_MANAGER'");
    }
    @Test void licensedPostgresBindingRoundTripBuildsOneVectorForTwoSkus() {
        var result=index.nearest(Path.of("src/test/resources/catalog-images/techzone-device.png"),100);
        assertThat(result.products()).hasSize(1);assertThat(result.products().getFirst().productId()).isEqualTo(2001);
        assertThat(result.products().getFirst().variantIds()).containsExactly(3001L,3002L);
        assertThat(result.products().getFirst().imageCredit()).containsEntry("license","CC0-1.0");
    }
    @Test void gateChangeDuringEncodingInvalidatesSnapshotInsteadOfReturningHiddenSku() {
        when(encoder.encode(any())).thenAnswer(a->{jdbc.update("update product set is_active=false where product_id=2001");double[] vector=new double[768];vector[0]=1;return new ImageEncoder.Encoded(model,vector);});
        assertThatThrownBy(()->index.nearest(Path.of("src/test/resources/catalog-images/techzone-device.png"),100)).isInstanceOf(ImageEncoder.Failure.class);
    }
}
