package techzone.infrastructure;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.techzone.bootstrap.TechZoneApplication;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(classes=TechZoneApplication.class,properties="techzone.catalog.images.root-dir=target/storefront-it-assets")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class StorefrontIT {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired techzone.application.service.LicensedCatalogImageImportService rights;
    @org.junit.jupiter.api.io.TempDir java.nio.file.Path temp;
    @Test void productSubtypeFieldsReachDetailSearchAndComparisonWithoutInventedValues() throws Exception {
        mvc.perform(get("/api/products/2001")).andExpect(status().isOk())
            .andExpect(jsonPath("$.product.attributes.computerType").value("Laptop"))
            .andExpect(jsonPath("$.product.attributes.formFactor").value("Clamshell"));
        mvc.perform(get("/api/products/2002")).andExpect(status().isOk())
            .andExpect(jsonPath("$.product.attributes.operatingSystemFamily").value("Android"))
            .andExpect(jsonPath("$.product.attributes.biometricMethods[0]").value("fingerprint"))
            .andExpect(jsonPath("$.product.attributes.ipRating").value("IP68"));
        mvc.perform(get("/api/products/2003")).andExpect(status().isOk())
            .andExpect(jsonPath("$.product.attributes.peripheralType").value("Dock"))
            .andExpect(jsonPath("$.product.attributes.connectionTypes[0]").value("USB-C"));
        mvc.perform(get("/api/products/2005")).andExpect(status().isOk())
            .andExpect(jsonPath("$.product.attributes.accessoryType").value("PhoneCase"))
            .andExpect(jsonPath("$.product.attributes.materials[0]").value("silicone"));
        mvc.perform(get("/api/products").param("query","TZ-ATLAS-16-512"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].product.attributes.computerType").value("Laptop"));
        mvc.perform(get("/api/products/compare").param("variantId","3001","3002"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.variants[0].product.attributes.formFactor").value("Clamshell"));
        jdbc.update("update computer set form_factor=null where product_id=2001");
        mvc.perform(get("/api/products/2001")).andExpect(status().isOk())
            .andExpect(jsonPath("$.product.attributes.formFactor").doesNotExist());
    }
    @Test void detailServesOnlyValidLicensedMappingAndRespectsImageEnvironment() throws Exception {
        jdbc.update("insert into user_account_role(user_id,role_code) values(1001,'STORE_MANAGER') on conflict do nothing");
        String hash=TechZoneFixtureFeedSource.sha256(java.nio.file.Files.readAllBytes(java.nio.file.Path.of("src/test/resources/catalog-images/techzone-device.png")));
        var image=new techzone.application.service.LicensedCatalogImageManifest.Image("display-fixture","classpath:catalog-images/techzone-device.png",hash,
                "https://example.test/attribution","CC0-1.0","https://creativecommons.org/publicdomain/zero/1.0/","TechZone geometric test fixture",
                "src/test/resources/catalog-images/LICENSE.md",java.util.List.of(new techzone.application.service.LicensedCatalogImageManifest.Binding("TZ-ATLAS-16-512","PRODUCT")));
        var manifest=new techzone.application.service.LicensedCatalogImageManifest("1","STOREFRONT_IT",java.time.Instant.now().minusSeconds(2),"SYNTHETIC_TEST","demo-customer-active",java.time.Instant.now().minusSeconds(1),java.util.List.of(image));
        var file=temp.resolve("rights.json");json.writeValue(file.toFile(),manifest);rights.importManifest(file.toUri().toString());
        mvc.perform(get("/api/products/2001")).andExpect(status().isOk())
                .andExpect(jsonPath("$.images.length()").value(2))
                .andExpect(jsonPath("$.images[0].variantId").value(3001))
                .andExpect(jsonPath("$.images[1].variantId").value(3002))
                .andExpect(jsonPath("$.images[0].license").value("CC0-1.0"))
                .andExpect(jsonPath("$.images[0].sourceUrl").value("https://example.test/attribution"));
        jdbc.update("update catalog_environment set environment='PRODUCTION' where singleton");
        mvc.perform(get("/api/products/2001")).andExpect(status().isOk()).andExpect(jsonPath("$.images").isEmpty());
        jdbc.update("update catalog_environment set environment='TEST' where singleton");
        // A valid rights row cannot authorize changed or missing bytes.
        jdbc.update("update catalog_image_asset set image_url='/catalog/licensed/"+"f".repeat(64)+".png' where source_key='STOREFRONT_IT'");
        mvc.perform(get("/api/products/2001")).andExpect(status().isOk()).andExpect(jsonPath("$.images").isEmpty());
    }
    @Test void comparisonSeparatesKnownUnverifiedAndUnknown() throws Exception {
        jdbc.update("update technical_spec set verified_at=null where variant_id=3001 and spec_key='CPU'");
        jdbc.update("update technical_spec set spec_value='  ' where variant_id=3002 and spec_key='CPU'");
        var body=json.readTree(mvc.perform(get("/api/products/compare").param("variantId","3001","3002"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        var row=java.util.stream.StreamSupport.stream(body.get("specificationRows").spliterator(),false)
                .filter(r -> r.get("key").asText().equals("CPU")).findFirst().orElseThrow();
        assertThat(row.get("key").asText()).isEqualTo("CPU");
        assertThat(row.get("values").get(0).get("known").asBoolean()).isTrue();
        assertThat(row.get("values").get(0).get("verified").asBoolean()).isFalse();
        assertThat(row.get("values").get(1).get("known").asBoolean()).isFalse();
        assertThat(row.get("values").get(1).get("verified").asBoolean()).isFalse();
    }
    @Test void recommendationLinksTheExactSkuAndOnlyPublishesValidatedLicensedImageMetadata() throws Exception {
        jdbc.update("insert into user_account_role(user_id,role_code) values(1001,'STORE_MANAGER') on conflict do nothing");
        String hash=TechZoneFixtureFeedSource.sha256(java.nio.file.Files.readAllBytes(java.nio.file.Path.of("src/test/resources/catalog-images/techzone-device.png")));
        var image=new techzone.application.service.LicensedCatalogImageManifest.Image("recommendation-fixture","classpath:catalog-images/techzone-device.png",hash,
                "https://example.test/accessory","CC0-1.0","https://creativecommons.org/publicdomain/zero/1.0/","TechZone geometric test fixture",
                "src/test/resources/catalog-images/LICENSE.md",java.util.List.of(new techzone.application.service.LicensedCatalogImageManifest.Binding("ORBIT-DOCK-12","VARIANT")));
        var manifest=new techzone.application.service.LicensedCatalogImageManifest("1","STOREFRONT_REC_IT",java.time.Instant.now().minusSeconds(2),"SYNTHETIC_TEST","demo-customer-active",java.time.Instant.now().minusSeconds(1),java.util.List.of(image));
        var file=temp.resolve("recommendation-rights.json");json.writeValue(file.toFile(),manifest);rights.importManifest(file.toUri().toString());
        mvc.perform(get("/api/products/variants/3001/recommendations")).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].productId").value(2003))
                .andExpect(jsonPath("$.items[0].variantId").value(3004))
                .andExpect(jsonPath("$.items[0].image.variantId").value(3004))
                .andExpect(jsonPath("$.items[0].image.sha256").value(hash))
                .andExpect(jsonPath("$.items[0].image.imageUrl").value("/catalog/licensed/"+hash+".png"))
                .andExpect(jsonPath("$.items[0].image.license").value("CC0-1.0"));
        jdbc.update("update catalog_environment set environment='PRODUCTION' where singleton");
        mvc.perform(get("/api/products/variants/3001/recommendations")).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].productId").value(2003))
                .andExpect(jsonPath("$.items[0].image").doesNotExist());
        jdbc.update("update catalog_environment set environment='TEST' where singleton");
        jdbc.update("update catalog_image_asset set image_url='/catalog/licensed/"+"f".repeat(64)+".png' where source_key='STOREFRONT_REC_IT'");
        mvc.perform(get("/api/products/variants/3001/recommendations")).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].image").doesNotExist());
    }
    @Test void detailExposesBackendAvailabilityAndNeverLegacyImageAsLicensed() throws Exception {
        mvc.perform(get("/api/products/2001")).andExpect(status().isOk())
                .andExpect(jsonPath("$.availability[0].variantId").value(3001))
                .andExpect(jsonPath("$.availability[0].sellableQuantity").isNumber())
                .andExpect(jsonPath("$.images").isArray()).andExpect(jsonPath("$.sources").isArray());
        mvc.perform(get("/api/products/2006")).andExpect(status().isNotFound());
        jdbc.update("update product set is_active=false where product_id=2001");
        mvc.perform(get("/api/products/2001")).andExpect(status().isNotFound());
    }
    @Test void capabilitiesArePublicButCartRequiresIdentity() throws Exception {
        mvc.perform(get("/api/storefront/config")).andExpect(status().isOk())
                .andExpect(jsonPath("$.authenticationMode").value("test"))
                .andExpect(jsonPath("$.testMode").value(true))
                .andExpect(jsonPath("$.testSubjectHeader").value("X-TechZone-Test-Subject"));
        mvc.perform(get("/api/cart")).andExpect(status().isUnauthorized());
    }
}
