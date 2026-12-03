package techzone.domain.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class ProductVariantTest {

    @Test
    void usesSalePriceOnlyWhenPresent() {
        Product product = new Computer(1, "Atlas", "TechZone", "Computer", null, null, true);
        ProductVariant variant = new ProductVariant(2, "ATLAS-16", "16 GB", new BigDecimal("100"),
                new BigDecimal("90"), 12, product);

        assertThat(variant.effectivePrice()).isEqualByComparingTo("90");
        variant.clearSalePrice();
        assertThat(variant.effectivePrice()).isEqualByComparingTo("100");
        assertThatIllegalArgumentException().isThrownBy(() -> variant.setSalePrice(new BigDecimal("101")));
    }
}
