package techzone.infrastructure;

import static org.assertj.core.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;

class ResendNotificationGatewayTest {
    private HttpServer server;
    private ResendNotificationGateway gateway;
    private Instant created;
    private final Instant now=Instant.parse("2026-11-27T01:00:00Z");
    private int status=200,calls;
    private final List<String> keys=new ArrayList<>(),bodies=new ArrayList<>();
    @BeforeEach void setup() throws Exception {
        created=now.minusSeconds(30);
        server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/emails",e->{calls++;keys.add(e.getRequestHeaders().getFirst("Idempotency-Key"));bodies.add(new String(e.getRequestBody().readAllBytes(),java.nio.charset.StandardCharsets.UTF_8));byte[] b="{\"id\":\"mock-delivery-id\"}".getBytes();e.sendResponseHeaders(status,b.length);e.getResponseBody().write(b);e.close();});server.start();
        gateway=new ResendNotificationGateway(new ObjectMapper(),"test-only-not-real-key","orders@example.org",URI.create("http://127.0.0.1:"+server.getAddress().getPort()+"/emails"),d->d.recipient().equals("customer@example.org")?created:null,Clock.fixed(now,ZoneOffset.UTC));
    }
    @AfterEach void stop(){server.stop(0);}
    private void send(){gateway.sendConfirmation("order-confirmed:42",42,"TZ-42","customer@example.org");}
    @Test void retriesSendTheSameProviderKeyAndImmutablePayload(){send();send();assertThat(keys).containsExactly("order-confirmed:42","order-confirmed:42");assertThat(bodies.get(0)).isEqualTo(bodies.get(1));assertThat(bodies.getFirst()).contains("customer@example.org","TZ-42");}
    @Test void permanentRejectionDiffersFromTransientProviderFailure(){status=429;assertThatThrownBy(this::send).isInstanceOf(IllegalStateException.class).isNotInstanceOf(PermanentNotificationException.class);status=500;assertThatThrownBy(this::send).isInstanceOf(IllegalStateException.class);status=422;assertThatThrownBy(this::send).isInstanceOfSatisfying(PermanentNotificationException.class,e->assertThat(e.code()).isEqualTo("NOTIFICATION_PROVIDER_REJECTED"));}
    @Test void retryStopsBeforeProviderDeduplicationWindowExpires(){created=now.minus(Duration.ofHours(23));assertThatThrownBy(this::send).isInstanceOfSatisfying(PermanentNotificationException.class,e->assertThat(e.code()).isEqualTo("DELIVERY_WINDOW_EXPIRED"));assertThat(calls).isZero();}
    @Test void cannotReplaceRecipientSnapshotOrDeliveryKey(){assertThatThrownBy(()->gateway.sendConfirmation("order-confirmed:42",42,"TZ-42","changed@example.org")).isInstanceOf(PermanentNotificationException.class);assertThatThrownBy(()->gateway.sendConfirmation("changed-key",42,"TZ-42","customer@example.org")).isInstanceOf(PermanentNotificationException.class);assertThat(calls).isZero();}
    @Test void expiredDeliveryBecomesTerminalEvenWhenCredentialsWereRemoved(){gateway=new ResendNotificationGateway(new ObjectMapper(),"","",URI.create("http://127.0.0.1"),d->now.minus(Duration.ofHours(24)),Clock.fixed(now,ZoneOffset.UTC));assertThatThrownBy(this::send).isInstanceOfSatisfying(PermanentNotificationException.class,e->assertThat(e.code()).isEqualTo("DELIVERY_WINDOW_EXPIRED"));assertThat(calls).isZero();}
}
