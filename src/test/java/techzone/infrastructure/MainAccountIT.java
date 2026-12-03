package techzone.infrastructure;

import static org.assertj.core.api.Assertions.*;
import com.techzone.bootstrap.TechZoneApplication;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.mock.env.MockEnvironment;
import techzone.application.service.CustomerAccountService;

@SpringBootTest(classes=TechZoneApplication.class)
@ActiveProfiles("test")
class MainAccountIT {
    @Autowired CustomerAccountService accounts;
    @Autowired CustomerRepository customers;
    @Autowired TechZoneDatabase db;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager manager;
    private final String subject="main-oidc-it-"+UUID.randomUUID();
    @AfterEach void cleanup() {
        var ids=jdbc.queryForList("select user_id from user_account where auth_subject=?",Long.class,subject);
        for(long id:ids) {
            jdbc.update("delete from user_account_role where user_id=?",id);jdbc.update("delete from user_account where user_id=?",id);
            jdbc.update("delete from customer where customer_id=?",id);jdbc.update("delete from app_user where user_id=?",id);
        }
    }
    @Test void concurrentFirstLoginsCreateExactlyOneCustomerAndCannotRewriteHistoricalEmail() throws Exception {
        var start=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(2)) {
            var a=pool.submit(()->{start.await();return accounts.registerVerifiedSubject(subject,"first@example.org");});
            var b=pool.submit(()->{start.await();return accounts.registerVerifiedSubject(subject,"first@example.org");});start.countDown();
            long id=a.get(10,TimeUnit.SECONDS).getCustomerId();assertThat(b.get(10,TimeUnit.SECONDS).getCustomerId()).isEqualTo(id);
            assertThat(accounts.registerVerifiedSubject(subject,"changed@example.org").getEmail()).isEqualTo("first@example.org");
            assertThat(jdbc.queryForObject("select count(*) from user_account where auth_subject=?",Integer.class,subject)).isEqualTo(1);
            assertThat(jdbc.queryForList("select role_code from user_account_role where user_id=?",String.class,id)).containsExactly("CUSTOMER");
        }
    }
    @Test void suspendedCustomerCannotReactivateItself() {
        long id=accounts.registerVerifiedSubject(subject,"valid@example.org").getCustomerId();
        jdbc.update("update user_account set account_status='SUSPENDED' where user_id=?",id);
        assertThatThrownBy(()->accounts.registerVerifiedSubject(subject,"valid@example.org")).isInstanceOf(IllegalStateException.class);
        assertThat(jdbc.queryForObject("select account_status from user_account where user_id=?",String.class,id)).isEqualTo("SUSPENDED");
    }
    @Test void invalidSubjectOrEmailNeverCreatesAnAccount() {
        assertThatThrownBy(()->accounts.registerVerifiedSubject(subject,"invalid")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->accounts.registerVerifiedSubject("\u00a0","valid@example.org")).isInstanceOf(IllegalArgumentException.class);
        assertThat(customers.findByAuthSubject(subject)).isNull();
    }
    @Test void mainCommercialGateRequiresExplicitApprovalEvenForLegacyVariants() {
        var env=new MockEnvironment();env.setActiveProfiles("production");var main=new CatalogApprovalPolicy(db,env);
        new TransactionTemplate(manager).executeWithoutResult(tx->{
            jdbc.update("delete from catalog_commercial_decision where variant_id=3001");
            assertThat(jdbc.queryForObject("select count(*) from product_variant v where v.variant_id=3001 and "+main.eligibilitySql("v"),Integer.class)).isZero();
            tx.setRollbackOnly();
        });
        assertThat(main.indexScope()).endsWith(":approvalPolicy=main-v1");
    }
}
