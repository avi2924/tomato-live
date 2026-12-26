package com.tomato.live.tracking;

import static java.lang.Math.*;

public final class Eta {
    private Eta() {}
    public record Point(double lat, double lng) {}

    public static double km(Point a, Point b) {
        double h = pow(sin(toRadians(b.lat-a.lat)/2),2)
            + cos(toRadians(a.lat))*cos(toRadians(b.lat))*pow(sin(toRadians(b.lng-a.lng)/2),2);
        return 12742 * asin(sqrt(min(1,max(0,h))));
    }

    public static Integer seconds(String status, Point rider, Point restaurant, Point destination) {
        if ("DELIVERED".equals(status)) return 0;
        if (rider == null || destination == null) return null;
        double distance;
        int buffer;
        if ("READY".equals(status) && restaurant != null) {
            distance = km(rider, restaurant) + km(restaurant, destination);
            buffer = 120;
        } else if ("PICKED_UP".equals(status)) {
            distance = km(rider, destination);
            buffer = 30;
        } else return null;
        return buffer + (int)ceil(distance * 1.3 / 25 * 3600);
    }
}
