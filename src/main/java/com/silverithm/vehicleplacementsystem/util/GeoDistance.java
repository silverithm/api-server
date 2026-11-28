package com.silverithm.vehicleplacementsystem.util;

/** 지구 위의 두 점 사이 거리 — haversine */
public final class GeoDistance {

    private static final double EARTH_RADIUS_M = 6_371_008.8;

    private GeoDistance() {
    }

    /** 미터 단위, 반올림한 정수 */
    public static int meters(double lat1, double lon1, double lat2, double lon2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        double c = 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
        return (int) Math.round(EARTH_RADIUS_M * c);
    }
}
