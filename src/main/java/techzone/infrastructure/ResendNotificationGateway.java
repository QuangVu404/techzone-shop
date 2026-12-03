package techzone.infrastructure;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.*;
import java.time.*;
import java.util.*;
import java.util.function.Function;
import org.springframework.jdbc.core.JdbcTemplate;

/** Provider-level stable key plus a conservative23h retry window (Resend deduplicates24h). */
public final class ResendNotificationGateway implements NotificationGateway {
    private final ObjectMapper mapper;
    private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).followRedirects(HttpClient.Redirect.NEVER).build();
    private final String apiKey,from;
    private final URI endpoint;
    private final Function<Delivery,Instant> createdAt;
    private final Clock clock;
    public ResendNotificationGateway(TechZoneDatabase db,ObjectMapper mapper,String apiKey,String from) {
        this(mapper,apiKey,from,URI.create("https://api.resend.com/emails"),delivery -> {
            var times=new JdbcTemplate(db.dataSource()).query("select created_at from confirmation_notification where order_id=? and delivery_key=? and order_number=? and recipient_email=?",
                (rs,n)->UtcJdbc.getInstant(rs,"created_at"),delivery.orderId(),delivery.key(),delivery.number(),delivery.recipient());
            return times.isEmpty()?null:times.getFirst();
        },Clock.systemUTC());
    }
    ResendNotificationGateway(ObjectMapper mapper,String apiKey,String from,URI endpoint,Function<Delivery,Instant> createdAt,Clock clock) {
        this.mapper=mapper;this.apiKey=apiKey;this.from=from;this.endpoint=endpoint;this.createdAt=createdAt;this.clock=clock;
    }
    @Override public boolean isConfigured(){return !apiKey.isBlank() && techzone.domain.customer.Customer.isValidConfirmationEmail(from);}
    @Override public void sendConfirmation(String key,long id,String number,String recipient) {
        if(!key.equals("order-confirmed:"+id) || !techzone.domain.customer.Customer.isValidConfirmationEmail(recipient))throw new PermanentNotificationException("INVALID_NOTIFICATION_CONTEXT");
        Instant created=createdAt.apply(new Delivery(key,id,number,recipient));
        if(created==null || created.isAfter(clock.instant()))throw new PermanentNotificationException("INVALID_NOTIFICATION_CONTEXT");
        if(!clock.instant().isBefore(created.plus(Duration.ofHours(23))))throw new PermanentNotificationException("DELIVERY_WINDOW_EXPIRED");
        if(!isConfigured())throw new IllegalStateException("Resend credentials/from-domain are not configured");
        try {
            byte[] payload=mapper.writeValueAsBytes(Map.of("from",from,"to",List.of(recipient),"subject","TechZone - Xac nhan don hang "+number,"text","Don hang "+number+" da duoc xac nhan. Vui long xem trang don hang TechZone de theo doi."));
            var request=HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(8)).header("Authorization","Bearer "+apiKey).header("Content-Type","application/json").header("Idempotency-Key",key).POST(HttpRequest.BodyPublishers.ofByteArray(payload)).build();
            var response=ProviderHttp.send(http,request);byte[] body=response.body();
            int status=response.statusCode();
            if(status>=400 && status<500 && status!=429)throw new PermanentNotificationException("NOTIFICATION_PROVIDER_REJECTED");
            if((status!=200 && status!=201) || body.length>65536 || mapper.readTree(body).path("id").asText().isBlank())throw new IllegalStateException("Notification provider unavailable");
        } catch(PermanentNotificationException e){throw e;}
        catch(InterruptedException e){Thread.currentThread().interrupt();throw new IllegalStateException("Notification interrupted");}
        catch(Exception e){throw new IllegalStateException("Notification provider unavailable");}
    }
    record Delivery(String key,long orderId,String number,String recipient){}
}
