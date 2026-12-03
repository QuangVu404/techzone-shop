package techzone.infrastructure;

import static org.assertj.core.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import techzone.domain.order.*;

class VnpayPaymentGatewayTest {
    private final ObjectMapper json=new ObjectMapper();
    private final Instant now=Instant.parse("2026-11-27T01:00:00Z");
    private final Clock clock=Clock.fixed(now,ZoneOffset.UTC);
    private HttpServer server;
    private VnpayPaymentGateway gateway;
    private String key;
    private Instant expires;
    private Map<String,String> response;
    private Map<String,String> query;
    private final AtomicInteger calls=new AtomicInteger();
    private boolean badSignature;
    private static final String SECRET="unit-test-only-not-a-merchant-secret";
    private static final List<String> FIELDS=List.of("vnp_ResponseId","vnp_Command","vnp_ResponseCode","vnp_Message","vnp_TmnCode","vnp_TxnRef","vnp_Amount","vnp_BankCode","vnp_PayDate","vnp_TransactionNo","vnp_TransactionType","vnp_TransactionStatus","vnp_OrderInfo","vnp_PromotionCode","vnp_PromotionAmount");
    @BeforeEach void setup() throws Exception {
        expires=now.plusSeconds(300);
        server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/query",exchange->{
            calls.incrementAndGet();
            query=json.readValue(exchange.getRequestBody(),json.getTypeFactory().constructMapType(HashMap.class,String.class,String.class));
            Map<String,String> r=new HashMap<>(response);r.putIfAbsent("vnp_TxnRef",query.get("vnp_TxnRef"));
            r.put("vnp_SecureHash",badSignature?"0".repeat(128):VnpayPaymentGateway.hmac(SECRET,FIELDS.stream().map(f->r.getOrDefault(f,"")).collect(java.util.stream.Collectors.joining("|"))));
            byte[] body=json.writeValueAsBytes(r);exchange.sendResponseHeaders(200,body.length);exchange.getResponseBody().write(body);exchange.close();
        });server.start();
        gateway=new VnpayPaymentGateway(json,"ABCD1234",SECRET,URI.create("https://merchant.invalid/pay"),URI.create("http://127.0.0.1:"+server.getAddress().getPort()+"/query"),"http://localhost:8080/?paymentReturn=1","127.0.0.1","",
            k->new VnpayPaymentGateway.Attempt(k.orderId(),k.providerKey(),k.method(),new BigDecimal("125000.00"),now.minusSeconds(60),expires,"PENDING_PAYMENT","PENDING"),clock);
        key=gateway.prepareProviderKey("techzone-order-42-attempt-1");
        response=new HashMap<>(Map.of("vnp_ResponseId","response1","vnp_Command","querydr","vnp_ResponseCode","00","vnp_TmnCode","ABCD1234","vnp_Amount","12500000","vnp_BankCode","VISA","vnp_TransactionNo","12345","vnp_TransactionType","01","vnp_TransactionStatus","00"));
    }
    @AfterEach void stop(){server.stop(0);}
    @Test void signedHostedUrlIsStableAndInitiationDoesNotChargeOrCallProvider() {
        var first=gateway.initiatePayment(42,new BigDecimal("125000"),key,PaymentMethod.CARD);
        assertThat(first.getState()).isEqualTo(GatewayPaymentState.PENDING);
        String url=first.getNextAction();assertThat(url).isEqualTo(gateway.initiatePayment(42,new BigDecimal("125000"),key,PaymentMethod.CARD).getNextAction());
        assertThat(url).contains("vnp_Amount=12500000","vnp_CreateDate=20261127075900","vnp_ExpireDate=20261127080500","vnp_BankCode=INTCARD");
        String signed=url.substring(url.indexOf('?')+1,url.indexOf("&vnp_SecureHash="));
        assertThat(url).endsWith("vnp_SecureHash="+VnpayPaymentGateway.hmac(SECRET,signed));assertThat(calls).hasValue(0);
    }
    @Test void hmacMatchesIndependentStandardVector() {
        assertThat(VnpayPaymentGateway.hmac("key","The quick brown fox jumps over the lazy dog")).isEqualTo("b42af09057bac1e2d41708e48a902e09b5ff7f12ab428a4fe86653c73dd248fb82f948a549f7b791a5b41915ee4d1ec3935357e4e2317250d0372afa2ebeeb3a");
    }
    @Test void onlySignedMatchingPaymentEvidenceConfirms() {
        var result=gateway.lookupPayment(42,key,PaymentMethod.CARD);
        assertThat(result.getState()).isEqualTo(GatewayPaymentState.CAPTURED);assertThat(result.getConfirmedAmount()).isEqualByComparingTo("125000");
        assertThat(query.get("vnp_SecureHash")).isEqualTo(VnpayPaymentGateway.hmac(SECRET,String.join("|",List.of("vnp_RequestId","vnp_Version","vnp_Command","vnp_TmnCode","vnp_TxnRef","vnp_TransactionDate","vnp_CreateDate","vnp_IpAddr","vnp_OrderInfo").stream().map(query::get).toList())));
        for(var entry:Map.of("vnp_Amount","1","vnp_TmnCode","WRONG000","vnp_TxnRef","wrong","vnp_BankCode","NCB","vnp_TransactionType","02").entrySet()) {
            String old=response.put(entry.getKey(),entry.getValue());assertThat(gateway.lookupPayment(42,key,PaymentMethod.CARD).getState()).isEqualTo(GatewayPaymentState.UNKNOWN);
            if(old==null)response.remove(entry.getKey());else response.put(entry.getKey(),old);
        }
        badSignature=true;assertThat(gateway.lookupPayment(42,key,PaymentMethod.CARD).getState()).isEqualTo(GatewayPaymentState.UNKNOWN);
    }
    @Test void replayRecoversOnlyLiveActionAndNeverCreatesAnotherAttempt() {
        response.put("vnp_TransactionStatus","01");String url=gateway.initiatePayment(42,new BigDecimal("125000"),key,PaymentMethod.CARD).getNextAction();
        assertThat(gateway.lookupContinuation(42,key,PaymentMethod.CARD).nextAction()).isEqualTo(url);
        assertThat(calls).hasValue(1);expires=now;
        assertThat(gateway.lookupContinuation(42,key,PaymentMethod.CARD)).isNull();assertThat(calls).hasValue(1);
        assertThatThrownBy(()->gateway.initiatePayment(42,new BigDecimal("125000"),key,PaymentMethod.CARD)).isInstanceOf(PaymentGatewayUnavailableException.class);
    }
    @Test void merchantNamespaceAndMethodAndAmountAreValidatedBeforeCheckoutPersistence() {
        assertThatThrownBy(()->gateway.lookupPayment(42,"another-provider-key",PaymentMethod.CARD)).isInstanceOf(PaymentGatewayUnavailableException.class);
        assertThatThrownBy(()->gateway.validateNewPayment(PaymentMethod.E_WALLET,BigDecimal.ONE)).isInstanceOf(PaymentGatewayUnavailableException.class);
        assertThatThrownBy(()->gateway.validateNewPayment(PaymentMethod.CARD,new BigDecimal("10000000000"))).isInstanceOf(IllegalArgumentException.class);
        assertThat(gateway.supportedPaymentMethods()).containsExactly(PaymentMethod.CARD,PaymentMethod.BANK_TRANSFER);
    }
}
