package techzone.infrastructure;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.*;
import org.springframework.core.env.*;
import org.springframework.jdbc.core.JdbcTemplate;
@Configuration
@Profile("production")
public class ProductionRuntimeConfiguration {
    @Bean ApplicationRunner productionGuard(TechZoneDatabase db,Environment env) {
        return args -> {
            if(env.acceptsProfiles(Profiles.of("test","demo")) || !"jwt".equals(env.getProperty("techzone.security.mode")))throw new IllegalStateException("Main runtime requires JWT and excludes test/demo profiles");
            var jdbc=new JdbcTemplate(db.dataSource());
            if(!"PRODUCTION".equals(jdbc.queryForObject("select environment from catalog_environment where singleton",String.class)))throw new IllegalStateException("Main runtime refuses a non-PRODUCTION database");
            if(jdbc.queryForObject("select count(*) from catalog_commercial_decision where decision='SYNTHETIC_TEST'",Long.class)!=0)throw new IllegalStateException("Synthetic commercial decisions cannot be promoted to the main database");
        };
    }
}
