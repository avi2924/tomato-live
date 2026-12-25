package com.tomato.live.support;

import com.tomato.live.tracking.TrackingService;
import com.tomato.live.tracking.TrackingService.Snapshot;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Service
public class SupportTools {
    private final TrackingService tracking;
    private final JdbcTemplate db;
    SupportTools(TrackingService tracking, JdbcTemplate db) {
        this.tracking=tracking;
        this.db=db;
    }

    record Caller(UUID id,String role) {}
    public record Answer(UUID order_id,String status,String payment_status,Integer eta_minutes,
                         String delay_reason,String answer,Snapshot tracking,String tool,String mode) {}
    record Evidence(String payment,long minutes,long expired) {}
    record Finding(String code,String text) {}

    void authorize(UUID order,Caller actor) {
        var ids=db.queryForList("SELECT customer_id FROM orders WHERE id=?",UUID.class,order);
        if (ids.isEmpty()) throw new ResponseStatusException(NOT_FOUND,"Order not found");
        if (!actor.role.equals("ADMIN") && !(actor.role.equals("CUSTOMER") && ids.getFirst().equals(actor.id)))
            throw new ResponseStatusException(FORBIDDEN,"Access denied");
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Answer execute(UUID order, Caller actor, ToolRouter.Choice choice) {
        if (choice.tool()==ToolRouter.Tool.reject_out_of_scope) {
            authorize(order,actor);
            return new Answer(order,null,null,null,null,"I can help with order tracking, arrival times and delivery delays.",
                null,choice.tool().name(),choice.mode());
        }
        var s=tracking.authorized(order,actor.id,actor.role);
        var e=db.queryForObject("""
            SELECT payment_status,
              GREATEST(0,floor(extract(epoch FROM now()-COALESCE(
                (SELECT changed_at FROM order_history WHERE order_id=o.id ORDER BY seq DESC LIMIT 1),
                o.created_at))/60)) AS minutes,
              (SELECT count(*) FROM rider_offers WHERE order_id=o.id AND
                (status='EXPIRED' OR (status='PENDING' AND expires_at<=now()))) AS expired
            FROM orders o WHERE id=?
            """,(rs,n)->new Evidence(rs.getString(1),rs.getLong(2),rs.getLong(3)),order);
        Finding f=classify(s,e);
        String text=switch(choice.tool()) {
            case reject_out_of_scope -> throw new IllegalStateException();
            case get_order_tracking -> trackingAnswer(s,e);
            case explain_delay -> trackingAnswer(s,e)+" "+f.text;
        };
        if (s.eta_minutes()!=null && s.eta_minutes()>0)
            text+=" Estimated arrival in "+s.eta_minutes()+" min.";
        return new Answer(order,s.status(),e.payment,s.eta_minutes(),f.code,text,s,choice.tool().name(),choice.mode());
    }

    static String trackingAnswer(Snapshot s,Evidence e) {
        return switch(s.status()) {
            case "PLACED" -> e.payment.equals("PAID") ? "Payment received. Your order is waiting for restaurant acceptance."
                : "Your order was placed. Payment confirmation is pending.";
            case "ACCEPTED" -> "The restaurant accepted your order and hasn't marked it ready yet.";
            case "READY" -> s.rider_id()==null ? "Your food is ready and waiting for a rider."
                : "Your food is ready. A rider is assigned and pickup is pending.";
            case "PICKED_UP" -> "The rider picked up your order. Delivery is pending.";
            case "DELIVERED" -> "Your order was delivered.";
            case "CANCELLED" -> "Your order was cancelled.";
            default -> throw new IllegalStateException("Unsupported order state");
        } + (Boolean.FALSE.equals(s.online()) ? " Live rider location is unavailable." : "");
    }

    static Finding classify(Snapshot s,Evidence e) {
        if (s.ended()) return new Finding("CLOSED","There is no active delivery to diagnose.");
        if (!e.payment.equals("PAID")) return new Finding("PAYMENT_PENDING","The restaurant can accept it once payment is confirmed.");
        if (Boolean.FALSE.equals(s.online()))
            return new Finding("RIDER_OFFLINE","There is no recent GPS update. The cause is unknown.");
        String duration="This stage has lasted "+e.minutes+" min.";
        if (s.status().equals("READY") && s.rider_id()==null)
            return new Finding("AWAITING_RIDER",duration+" Expired rider offers: "+e.expired+".");
        if (s.status().equals("PLACED") && e.minutes>=5)
            return new Finding("RESTAURANT_ACCEPTANCE_WAIT",duration);
        if (s.status().equals("ACCEPTED") && e.minutes>=20)
            return new Finding("PREPARATION_WAIT",duration);
        if (s.status().equals("READY") && e.minutes>=10)
            return new Finding("PICKUP_WAIT",duration);
        if (s.status().equals("PICKED_UP") && e.minutes>=30)
            return new Finding("DELIVERY_WAIT",duration+" The cause is unconfirmed.");
        return new Finding("UNKNOWN","The available data does not establish a cause for delay.");
    }
}
