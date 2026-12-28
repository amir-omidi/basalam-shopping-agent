package com.basalam.model;

import java.util.List;

public record ShippingInfo(
        long productId,
        long vendorId,
        List<Zone> shippingZones,
        List<FreeZone> freeShippingZones
) {
    public record Zone(long id, String title) {}

    public record FreeZone(long id, String title, Long threshold) {}
}
