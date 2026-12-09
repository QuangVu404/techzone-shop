package techzone.infrastructure;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Function;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.jdbc.core.JdbcTemplate;
import techzone.domain.order.*;

/** VNPAY2.1 hosted payments. No funds are attested from browser redirects. */
public final class VnpayPaymentGateway implements PaymentGateway {
    private static final DateTimeFormatter DATE=DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZoneId.of("Asia/Ho_Chi_Minh"));
    private static final List<String> RESPONSE_FIELDS=List.of("vnp_ResponseId","vnp_Command","vnp_ResponseCode","vnp_Message","vnp_TmnCode","vnp_TxnRef","vnp_Amount","vnp_BankCode","vnp_PayDate","vnp_TransactionNo","vnp_TransactionType","vnp_TransactionStatus","vnp_OrderInfo","vnp_PromotionCode","vnp_PromotionAmount");
    private final ObjectMapper mapper;
    private final HttpClient http;
    private final String merchant,secret,returnUrl,ip,walletCode,prefix;
    private final URI payUrl,queryUrl;
    private final Function<AttemptKey,Attempt> attempts;
    private final Clock clock;

    public VnpayPaymentGateway(TechZoneDatabase db,ObjectMapper mapper,String merchant,String secret,String payUrl,String queryUrl,String returnUrl,String ip,String walletCode) {
        this(mapper,merchant,secret,URI.create(payUrl),URI.create(queryUrl),returnUrl,ip,walletCode,key -> {
            var rows=new JdbcTemplate(db.dataSource()).query("""
                select o.created_at,o.order_status,p.payment_status,p.amount,
                  (select min(r.expires_at) from stock_reservation r join order_item i using(order_item_id) where i.order_id=o.order_id) expires_at
                from payment p join sales_order o using(order_id)
                where p.order_id=? and p.provider_key=? and p.payment_method=?
                """,(rs,n)->new Attempt(key.orderId(),key.providerKey(),key.method(),rs.getBigDecimal("amount"),
                    UtcJdbc.getInstant(rs,"created_at"),UtcJdbc.getInstant(rs,"expires_at"),rs.getString("order_status"),rs.getString("payment_status")),key.orderId(),key.providerKey(),key.method().name());
            return rows.isEmpty()?null:rows.getFirst();
        },Clock.systemUTC());
        if(!this.payUrl.getScheme().equals("https") || !this.queryUrl.getScheme().equals("https"))throw new IllegalArgumentException("VNPAY endpoints require HTTPS");
    }
    VnpayPaymentGateway(ObjectMapper mapper,String merchant,String secret,URI payUrl,URI queryUrl,String returnUrl,String ip,String walletCode,Function<AttemptKey,Attempt> attempts,Clock clock) {
        this.mapper=mapper;this.merchant=merchant.trim();this.secret=secret;this.payUrl=payUrl;this.queryUrl=queryUrl;this.returnUrl=returnUrl;this.ip=ip;this.walletCode=walletCode.trim();this.attempts=attempts;this.clock=clock;
        this.http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).followRedirects(HttpClient.Redirect.NEVER).build();
        this.prefix="vnpay-"+digest(merchant+"|"+payUrl+"|"+queryUrl+"|"+returnUrl).substring(0,16)+"-";
    }
    @Override public boolean isConfigured() { return merchant.matches("[A-Za-z0-9]{8}") && !secret.isBlank() && !returnUrl.isBlank() && !ip.isBlank(); }
    @Override public List<PaymentMethod> supportedPaymentMethods(){return walletCode.isBlank()?List.of(PaymentMethod.CARD,PaymentMethod.BANK_TRANSFER):List.of(PaymentMethod.values());}
    @Override public void validateNewPayment(PaymentMethod method,BigDecimal amount) {
        if(!isConfigured())throw unavailable();
        if(method==PaymentMethod.E_WALLET && walletCode.isBlank())throw new PaymentGatewayUnavailableException("VNPAY wallet channel is not configured for this merchant");
        String units;
        try {units=amount.movePointRight(2).toBigIntegerExact().toString();}
        catch(ArithmeticException e){throw new IllegalArgumentException("Amount is outside the VNPAY VND representation");}
        if(amount.signum()<=0 || units.length()>12)throw new IllegalArgumentException("Amount is outside the VNPAY VND representation");
    }
    @Override public String prepareProviderKey(String key) { if(!isConfigured())throw unavailable();return prefix+key; }
    private Attempt context(long id,String key,PaymentMethod method) {
        if(!isConfigured() || !key.startsWith(prefix))throw unavailable();
        Attempt a=attempts.apply(new AttemptKey(id,key,method));
        if(a==null || a.createdAt()==null || a.expiresAt()==null)throw new PaymentGatewayUnavailableException("Saved VNPAY attempt context is missing");
        return a;
    }
    @Override public GatewayPaymentResult initiatePayment(long id,BigDecimal amount,String key,PaymentMethod method) {
        validateNewPayment(method,amount);Attempt a=context(id,key,method);
        if(a.amount().compareTo(amount)!=0)throw new IllegalArgumentException("Gateway amount differs from committed attempt");
        if(!clock.instant().isBefore(a.expiresAt()) || !a.orderStatus().equals("PENDING_PAYMENT") || !a.paymentStatus().equals("PENDING"))throw new PaymentGatewayUnavailableException("Payment action is no longer valid");
        return observation(a,GatewayPaymentState.PENDING,null,null,null,url(a));
    }
    private String url(Attempt a) {
        Map<String,String> p=new TreeMap<>();p.put("vnp_Version","2.1.0");p.put("vnp_Command","pay");p.put("vnp_TmnCode",merchant);
        p.put("vnp_Amount",a.amount().movePointRight(2).toBigIntegerExact().toString());p.put("vnp_CurrCode","VND");p.put("vnp_TxnRef",reference(a));
        p.put("vnp_OrderInfo","TechZone order "+a.orderId());p.put("vnp_OrderType","other");p.put("vnp_Locale","vn");p.put("vnp_ReturnUrl",returnUrl);
        p.put("vnp_IpAddr",ip);p.put("vnp_CreateDate",DATE.format(a.createdAt()));p.put("vnp_ExpireDate",DATE.format(a.expiresAt()));
        p.put("vnp_BankCode",switch(a.method()){case CARD->"INTCARD";case BANK_TRANSFER->"VNBANK";case E_WALLET->walletCode;case COD->throw new PaymentGatewayUnavailableException("VNPAY does not support COD");});
        String data=p.entrySet().stream().map(e->encode(e.getKey())+"="+encode(e.getValue())).collect(java.util.stream.Collectors.joining("&"));
        return payUrl+"?"+data+"&vnp_SecureHash="+hmac(secret,data);
    }
    @Override public Continuation lookupContinuation(long id,String key,PaymentMethod method) {
        Attempt a=context(id,key,method);
        if(!clock.instant().isBefore(a.expiresAt()) || !a.orderStatus().equals("PENDING_PAYMENT") || !a.paymentStatus().equals("PENDING"))return null;
        var result=lookupPayment(id,key,method);
        return result.getState()==GatewayPaymentState.PENDING || result.getState()==GatewayPaymentState.NOT_FOUND ? new Continuation(url(a),a.expiresAt()):null;
    }
    @Override public GatewayPaymentResult lookupPayment(long id,String key,PaymentMethod method) {
        Attempt a=context(id,key,method);
        try {
            Map<String,String> p=new LinkedHashMap<>();p.put("vnp_RequestId",UUID.randomUUID().toString().replace("-",""));p.put("vnp_Version","2.1.0");p.put("vnp_Command","querydr");p.put("vnp_TmnCode",merchant);
            p.put("vnp_TxnRef",reference(a));p.put("vnp_TransactionDate",DATE.format(a.createdAt()));p.put("vnp_CreateDate",DATE.format(clock.instant()));p.put("vnp_IpAddr",ip);p.put("vnp_OrderInfo","TechZone order "+id);
            p.put("vnp_SecureHash",hmac(secret,String.join("|",p.values())));
            var request=HttpRequest.newBuilder(queryUrl).timeout(Duration.ofSeconds(8)).header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofByteArray(mapper.writeValueAsBytes(p))).build();
            var response=ProviderHttp.send(http,request);byte[] bytes=response.body();
            if(response.statusCode()!=200 || bytes.length>65536)return unknown(a);
            var json=mapper.readTree(bytes);Map<String,String> r=new HashMap<>();json.fields().forEachRemaining(e->{if(e.getValue().isTextual())r.put(e.getKey(),e.getValue().asText());});
            String signed=RESPONSE_FIELDS.stream().map(f->r.getOrDefault(f,"")).collect(java.util.stream.Collectors.joining("|"));
            if(!MessageDigest.isEqual(hmac(secret,signed).getBytes(StandardCharsets.US_ASCII),r.getOrDefault("vnp_SecureHash","").toLowerCase(Locale.ROOT).getBytes(StandardCharsets.US_ASCII))
                || !merchant.equals(r.get("vnp_TmnCode")) || !reference(a).equals(r.get("vnp_TxnRef")) || !"querydr".equals(r.get("vnp_Command")))return unknown(a);
            if("91".equals(r.get("vnp_ResponseCode")))return observation(a,GatewayPaymentState.NOT_FOUND,null,null,null,null);
            if(!"00".equals(r.get("vnp_ResponseCode")))return unknown(a);
            String status=r.get("vnp_TransactionStatus");
            if("01".equals(status))return observation(a,GatewayPaymentState.PENDING,null,null,null,null);
            if(!"00".equals(status) && !"02".equals(status))return unknown(a);
            String no=r.getOrDefault("vnp_TransactionNo","");String cents=r.getOrDefault("vnp_Amount","");String bank=r.getOrDefault("vnp_BankCode","");
            if(!no.matches("[0-9]{1,15}") || no.matches("0+") || !cents.matches("[0-9]{1,12}") || !"01".equals(r.get("vnp_TransactionType")) || !channelMatches(a.method(),bank))return unknown(a);
            BigDecimal amount=new BigDecimal(cents).movePointLeft(2);
            if(amount.compareTo(a.amount())!=0)return unknown(a);
            if("02".equals(status))return observation(a,GatewayPaymentState.DECLINED,no,null,null,null);
            return observation(a,a.method()==PaymentMethod.CARD?GatewayPaymentState.CAPTURED:GatewayPaymentState.CONFIRMED,no,amount,bank,null);
        } catch(InterruptedException e) {Thread.currentThread().interrupt();return unknown(a);}
        catch(Exception e) {return unknown(a);}
    }
    private boolean channelMatches(PaymentMethod method,String bank) {
        boolean card=Set.of("VISA","MASTERCARD","JCB","AMEX","INTCARD").contains(bank.toUpperCase(Locale.ROOT));
        return switch(method){case CARD->card;case BANK_TRANSFER->!bank.isBlank() && !card && (walletCode.isBlank() || !bank.equalsIgnoreCase(walletCode));case E_WALLET->!walletCode.isBlank() && bank.equalsIgnoreCase(walletCode);case COD->false;};
    }
    private GatewayPaymentResult unknown(Attempt a){return observation(a,GatewayPaymentState.UNKNOWN,null,null,null,null);}
    private GatewayPaymentResult observation(Attempt a,GatewayPaymentState state,String ref,BigDecimal amount,String bank,String action) {
        return new GatewayPaymentResult(0,state,a.method(),ref,amount,clock.instant(),a.method()==PaymentMethod.BANK_TRANSFER && ref!=null?"VNPAY-"+ref:null,a.method()==PaymentMethod.E_WALLET && ref!=null?bank:null,action);
    }
    private static String reference(Attempt a){return digest(a.providerKey()).substring(0,32);}
    private static String encode(String s){return URLEncoder.encode(s,StandardCharsets.UTF_8);}
    static String hmac(String key,String value){try{Mac m=Mac.getInstance("HmacSHA512");m.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8),"HmacSHA512"));return HexFormat.of().formatHex(m.doFinal(value.getBytes(StandardCharsets.UTF_8)));}catch(GeneralSecurityException e){throw new IllegalStateException("VNPAY signature unavailable",e);}}
    private static String digest(String value){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}}
    private PaymentGatewayUnavailableException unavailable(){return new PaymentGatewayUnavailableException("VNPAY merchant configuration is missing or does not match this saved attempt");}
    @Override public void cancel(String reference){throw new PaymentGatewayUnavailableException("Hosted payment cancellation/refund requires the merchant recovery workflow");}
    @Override public GatewayPaymentResult capture(String reference,String key){throw new PaymentGatewayUnavailableException("VNPAY hosted payments do not expose deferred capture through this contract");}
    record AttemptKey(long orderId,String providerKey,PaymentMethod method){}
    record Attempt(long orderId,String providerKey,PaymentMethod method,BigDecimal amount,Instant createdAt,Instant expiresAt,String orderStatus,String paymentStatus){}
}
