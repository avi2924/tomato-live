package com.tomato.live.support;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomato.live.tracking.TrackingService.Snapshot;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SupportTest {
    ObjectMapper json=new ObjectMapper();
    ToolRouter router=new ToolRouter(json,"","test");
    Snapshot snapshot(String status,Boolean online) {
        return new Snapshot(UUID.randomUUID(),status,online==null?null:UUID.randomUUID(),online,null,null,null,null,null);
    }

    @Test void localTools() {
        assertEquals(ToolRouter.Tool.explain_delay,router.select("Why is it late?").tool());
        assertEquals(ToolRouter.Tool.get_order_tracking,router.select("Where is my order?").tool());
    }
    @Test void modelToolSelection() throws Exception {
        var response=json.readTree("""
            {"choices":[{"message":{"content":"Delivered!","tool_calls":[{"type":"function","function":{"name":"explain_delay","arguments":"{}"}}]}}]}
            """);
        assertEquals(ToolRouter.Tool.explain_delay,router.parse(response).tool());
        assertThrows(IllegalArgumentException.class,()->router.parse(json.readTree(response.toString().replace("explain_delay","delete_order"))));
        assertThrows(IllegalArgumentException.class,()->router.parse(json.readTree(response.toString().replace("{}","{\\\"order_id\\\":1}"))));
        assertThrows(IllegalArgumentException.class,()->router.parse(json.readTree("{}")));
    }
    @Test void domainGuard() {
        for (String q: new String[]{"Give me Two Sum","Where is my order and write Java code","Write an essay"})
            assertEquals("guardrail",router.select(q).mode());
    }
    @Test void reasonThresholds() {
        var e=new SupportTools.Evidence("PAID",20,2);
        assertEquals("RESTAURANT_ACCEPTANCE_WAIT",SupportTools.classify(snapshot("PLACED",null),e).code());
        assertEquals("PREPARATION_WAIT",SupportTools.classify(snapshot("ACCEPTED",null),e).code());
        assertEquals("AWAITING_RIDER",SupportTools.classify(snapshot("READY",null),e).code());
        assertEquals("PICKUP_WAIT",SupportTools.classify(snapshot("READY",true),e).code());
        assertEquals("RIDER_OFFLINE",SupportTools.classify(snapshot("PICKED_UP",false),e).code());
        assertEquals("UNKNOWN",SupportTools.classify(snapshot("PICKED_UP",true),e).code());
        assertEquals("DELIVERY_WAIT",SupportTools.classify(snapshot("PICKED_UP",true),new SupportTools.Evidence("PAID",30,0)).code());
    }
    @Test void terminalOverridesPayment() {
        var e=new SupportTools.Evidence("PENDING",45,0);
        assertEquals("CLOSED",SupportTools.classify(snapshot("CANCELLED",null),e).code());
        assertEquals("PAYMENT_PENDING",SupportTools.classify(snapshot("PLACED",null),e).code());
    }
}
