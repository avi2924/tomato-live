package com.tomato.live.tracking;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import com.tomato.live.tracking.Eta.Point;

class EtaTest {
    Point shop = new Point(0,0), home = new Point(0,0.02), rider = new Point(0,0.01);

    @Test void distanceAndRoute() {
        assertEquals(1.112,Eta.km(shop,rider),0.002);
        assertTrue(Eta.seconds("READY",rider,shop,home) > Eta.seconds("PICKED_UP",rider,shop,home));
    }
    @Test void movement() {
        assertTrue(Eta.seconds("PICKED_UP",shop,shop,home) > Eta.seconds("PICKED_UP",rider,shop,home));
        assertEquals(30,Eta.seconds("PICKED_UP",home,shop,home));
    }
    @Test void unavailable() {
        assertNull(Eta.seconds("READY",null,shop,home));
        assertNull(Eta.seconds("PICKED_UP",rider,shop,null));
        assertNull(Eta.seconds("PLACED",rider,shop,home));
    }
    @Test void terminal() {
        assertEquals(0,Eta.seconds("DELIVERED",null,null,null));
        assertNull(Eta.seconds("CANCELLED",rider,shop,home));
    }
}
