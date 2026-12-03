package techzone.presentation.controller;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import techzone.application.service.CustomerAccountService;
@RestController
@Profile({"production","demo"})
public class AccountController {
    private final CustomerAccountService accounts;
    public AccountController(CustomerAccountService accounts){this.accounts=accounts;}
    @PostMapping("/api/account/bootstrap")
    public View bootstrap(@AuthenticationPrincipal Jwt jwt) {
        if(jwt==null)throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        try {
            var customer=accounts.registerVerifiedSubject(jwt.getSubject(),jwt.getClaimAsString("email"));
            return new View(customer.getCustomerId(),jwt.getIssuer().toString(),jwt.getSubject());
        } catch(IllegalArgumentException|IllegalStateException e){throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Account cannot be used as an active customer");}
    }
    public record View(long customerId,String issuer,String subject){}
}
