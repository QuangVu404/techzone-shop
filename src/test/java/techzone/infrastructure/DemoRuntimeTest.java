package techzone.infrastructure;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.math.BigDecimal;
import java.nio.file.*;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.*;
import org.springframework.mock.env.MockEnvironment;
import techzone.domain.order.*;

class DemoRuntimeTest {
    @TempDir Path inbox;
    @Test void localNotificationSurvivesRestartAndRejectsChangedDeliveryContext() throws Exception {
        new DemoNotificationGateway(inbox).sendConfirmation("order-confirmed:42",42,"TZ42","buyer@example.test");
        Path file=inbox.resolve("order-42.txt");var modified=Files.getLastModifiedTime(file);
        new DemoNotificationGateway(inbox).sendConfirmation("order-confirmed:42",42,"TZ42","buyer@example.test");
        assertThat(Files.readString(file)).contains("CONFIRMED","buyer@example.test");
        assertThat(Files.getLastModifiedTime(file)).isEqualTo(modified);
        assertThatThrownBy(()->new DemoNotificationGateway(inbox).sendConfirmation("order-confirmed:42",42,"TZ42","other@example.test"))
            .isInstanceOf(IllegalStateException.class);
        try(var files=Files.list(inbox)) { assertThat(files.count()).isEqualTo(1); }
    }
    @Test void refusesProductionDatabaseAndMixedProfiles() {
        JdbcTemplate jdbc=mock(JdbcTemplate.class);var env=new MockEnvironment();env.setActiveProfiles("demo");
        when(jdbc.queryForObject("select environment from catalog_environment where singleton",String.class)).thenReturn("PRODUCTION");
        assertThatThrownBy(()->new DemoRuntimeConfiguration(env,jdbc)).isInstanceOf(IllegalStateException.class);
        when(jdbc.queryForObject("select environment from catalog_environment where singleton",String.class)).thenReturn("DEMO");
        assertThatCode(()->new DemoRuntimeConfiguration(env,jdbc)).doesNotThrowAnyException();
        env.setActiveProfiles("demo","production");
        assertThatThrownBy(()->new DemoRuntimeConfiguration(env,jdbc)).isInstanceOf(IllegalStateException.class);
    }
    @Test void pendingThenDurableSettlementForEveryMethodWithoutWrites() {
        Instant created=Instant.parse("2026-11-30T00:00:00Z");
        JdbcTemplate jdbc=new JdbcTemplate() {
            @Override public <T> T queryForObject(String sql,RowMapper<T> mapper,Object... args) {
                assertThat(args).containsExactly(42L,"demo-v1:attempt",((String)args[2]));
                try {
                    ResultSet rs=mock(ResultSet.class);
                    when(rs.getBigDecimal("amount")).thenReturn(new BigDecimal("100000"));
                    when(rs.getTimestamp(eq("created_at"),any(java.util.Calendar.class))).thenReturn(Timestamp.from(created));
                    return mapper.mapRow(rs,0);
                } catch(java.sql.SQLException e) { throw new IllegalStateException(e); }
            }
        };
        for(var method:PaymentMethod.values()) {
            var early=new DemoPaymentGateway(jdbc,Clock.fixed(created.plusSeconds(1),ZoneOffset.UTC));
            assertThat(early.initiatePayment(42,new BigDecimal("100000"),"demo-v1:attempt",method).getState()).isEqualTo(GatewayPaymentState.PENDING);
            var restarted=new DemoPaymentGateway(jdbc,Clock.fixed(created.plusSeconds(4),ZoneOffset.UTC));
            var paid=restarted.lookupPayment(42,"demo-v1:attempt",method);
            assertThat(paid.getState()).isEqualTo(method==PaymentMethod.CARD?GatewayPaymentState.CAPTURED:GatewayPaymentState.CONFIRMED);
            assertThat(paid.getConfirmedAmount()).isEqualByComparingTo("100000");
            assertThat(paid.getProviderReference()).isEqualTo(restarted.lookupPayment(42,"demo-v1:attempt",method).getProviderReference());
            assertThat(new DemoPaymentGateway(jdbc,Clock.fixed(created.plusSeconds(901),ZoneOffset.UTC)).lookupContinuation(42,"demo-v1:attempt",method)).isNull();
            assertThatThrownBy(()->early.initiatePayment(42,BigDecimal.ONE,"demo-v1:attempt",method)).isInstanceOf(IllegalArgumentException.class);
        }
    }
}
