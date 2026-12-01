package com.bike.server.pi;

public interface PiOrderBindingService {
    void requireStockForWarehouse(long warehouseId, java.util.Map<Long, Long> remaining, long excludedSeriesId);
    void requireConfirmableBinding(PiView pi);
    void requireConsistentFulfillment(PiView pi);
}
