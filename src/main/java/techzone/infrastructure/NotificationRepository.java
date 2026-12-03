package techzone.infrastructure;

import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class NotificationRepository {
    private final JdbcTemplate jdbc;
    public NotificationRepository(TechZoneDatabase database) { jdbc=new JdbcTemplate(database.dataSource()); }

    public List<Long> findDue(int limit, Instant at) {
        return jdbc.queryForList("select order_id from confirmation_notification where notification_status='PENDING' "
                + "and next_attempt_at<=? order by next_attempt_at,order_id limit ?",Long.class,UtcJdbc.timestamp(at),limit);
    }

    public Message findDue(long orderId, Instant at) {
        var rows=jdbc.query("select n.* from confirmation_notification n join sales_order o using(order_id) "
                + "where n.order_id=? and n.notification_status='PENDING' and n.next_attempt_at<=? "
                + "and o.order_status in ('CONFIRMED','FULFILLING','COMPLETED')",(rs,n) -> new Message(
                        rs.getLong("order_id"),rs.getString("delivery_key"),rs.getString("order_number"),rs.getString("recipient_email")),
                orderId,UtcJdbc.timestamp(at));
        return rows.isEmpty()?null:rows.getFirst();
    }

    @Transactional
    public void delivered(long id, Instant at) {
        jdbc.update("update confirmation_notification set notification_status='SENT',attempt_count=attempt_count+1,"
                + "sent_at=?,last_error=null where order_id=? and notification_status='PENDING'",UtcJdbc.timestamp(at),id);
    }

    @Transactional
    public void failed(long id, Instant retryAt, Exception failure) {
        // Persist a bounded diagnostic without addresses or provider payloads.
        jdbc.update("update confirmation_notification set attempt_count=attempt_count+1,next_attempt_at=?,last_error=? "
                + "where order_id=? and notification_status='PENDING'",UtcJdbc.timestamp(retryAt),failure.getClass().getSimpleName(),id);
    }

    @Transactional
    public void permanentlyFailed(long id) {
        permanentlyFailed(id,"INVALID_RECIPIENT");
    }

    @Transactional
    public void permanentlyFailed(long id,String code) {
        if(!code.matches("[A-Z_]{1,80}"))throw new IllegalArgumentException("Invalid diagnostic code");
        jdbc.update("update confirmation_notification set notification_status='FAILED',attempt_count=attempt_count+1,"
                + "last_error=? where order_id=? and notification_status='PENDING'",code,id);
    }

    public record Message(long orderId, String deliveryKey, String orderNumber, String recipientEmail) { }
}
