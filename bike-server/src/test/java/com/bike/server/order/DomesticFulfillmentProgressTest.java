package com.bike.server.order;

import static org.assertj.core.api.Assertions.assertThat;
import java.util.Set;
import org.junit.jupiter.api.Test;

class DomesticFulfillmentProgressTest {
    @Test
    void stockReturnInvalidatesDeliveryAndClosureEvenWithRecordedConfirmations() {
        var order = new SalesOrderView();
        order.setOrderQty(2);
        order.setShippedQty(2);
        order.setStatus("SHIPPED");
        order.setTransportArrangement("SELLER_ARRANGED");
        var recorded = Set.of("DISPATCH_SHEET", "PREPARED", "RECEIVED", "SETTLED", "CASE_CLOSED");
        assertThat(DomesticFulfillmentServiceImpl.progress(order, recorded, true, true))
                .hasSize(12).allMatch(DomesticFulfillmentService.Step::completed);
        order.setStatus("PARTIAL_SHIPPED");
        order.setShippedQty(1);
        assertThat(DomesticFulfillmentServiceImpl.progress(order, recorded, true, true))
                .filteredOn(step -> Set.of("RECEIVED", "DISPATCHED", "CASE_CLOSED").contains(step.code()))
                .noneMatch(DomesticFulfillmentService.Step::completed);
    }

    @Test
    void expiredReservationCannotBeOverriddenByHistoricalManualInventoryCheck() {
        var order = new SalesOrderView();
        order.setStatus("CONFIRMED");
        order.setReservationStatus("EXPIRED_REQUIRES_REACQUIRE");
        assertThat(DomesticFulfillmentServiceImpl.progress(order, Set.of("INVENTORY"), false, false))
                .filteredOn(step -> "INVENTORY".equals(step.code()))
                .singleElement().satisfies(step -> {
                    assertThat(step.completed()).isFalse();
                    assertThat(step.canConfirm()).isFalse();
                });
    }
}
