package techzone.domain.order;

import static org.assertj.core.api.Assertions.*;
import org.junit.jupiter.api.Test;
import techzone.domain.customer.FullName;
import techzone.domain.customer.Customer;

class CheckoutValidationTest {
    @Test void requiredTextRejectsUnicodeWhitespaceIncludingNbsp() {
        for (String blank : new String[]{"", " ", "\u00a0", "\u202f\u2007", "\u0085\ufeff\t"}) {
            assertThatThrownBy(() -> new FullName(0,blank,null,null,null)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> contact(blank,"VN")).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(new FullName(0,"Nguyễn An",null,null,null).getDisplayName()).isEqualTo("Nguyễn An");
    }
    @Test void countryUsesTwoAsciiLettersBeforeCaseConversion() {
        for(String country : new String[]{"12","V1","éN","ıN","ß","V","VNN"})
            assertThatThrownBy(() -> contact("Address",country)).isInstanceOf(IllegalArgumentException.class);
        assertThat(contact("Address","vn").getCountryCode()).isEqualTo("VN");
    }
    @Test void confirmationEmailPolicyIsBoundedAndDoesNotNormalizeHistoricalRecipients() {
        for(String email : new String[]{"", "\u00a0", "a@b", ".a@example.test", "a..b@example.test", "x@-bad.test", "x@example.test ", "a".repeat(65)+"@example.test"})
            assertThat(Customer.isValidConfirmationEmail(email)).as(email).isFalse();
        assertThat(Customer.isValidConfirmationEmail(null)).isFalse();
        assertThat(Customer.isValidConfirmationEmail("buyer+tag@example.test")).isTrue();
    }
    private ShippingContact contact(String address,String country) {
        return new ShippingContact(0,"0900000001",address,null,null,null,null,country,null,new FullName(0,"Buyer",null,null,null));
    }
}
