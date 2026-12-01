package com.bike.server.pi;

public record PiWarehouseSkuStock(long warehouseId, String warehouseName, String warehouseStatus,
        long skuId, String skuCode, long physicalQty, long quarantinedQty, long reservedQty) {
    public long getAvailableQty() {
        return Math.max(0, physicalQty - quarantinedQty - reservedQty);
    }
}
