package techzone.application.service;
import org.springframework.stereotype.Service;
import techzone.domain.customer.Customer;
import techzone.infrastructure.CustomerRepository;
/** Bridges a verified external identity to the existing Customer aggregate. */
@Service
public class CustomerAccountService {
    private final CustomerRepository customers;
    public CustomerAccountService(CustomerRepository customers){this.customers=customers;}
    public Customer registerVerifiedSubject(String subject,String email) {
        if(subject==null || subject.length()>255 || subject.codePoints().allMatch(c->Character.isWhitespace(c)||Character.isSpaceChar(c)) || !Customer.isValidConfirmationEmail(email))
            throw new IllegalArgumentException("A valid subject and email from the configured identity provider are required");
        Customer customer=customers.createForVerifiedSubject(subject,email);
        if(customer==null)throw new IllegalStateException("Account is suspended or is not a customer");
        return customer;
    }
}
