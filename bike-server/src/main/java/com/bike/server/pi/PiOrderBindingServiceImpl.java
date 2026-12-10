package com.bike.server.pi;

import com.bike.server.common.BusinessException;
import com.bike.server.order.OrderMapper;
import com.bike.server.order.OrderReservationMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PiOrderBindingServiceImpl implements PiOrderBindingService {
    @org.springframework.beans.factory.annotation.Autowired private com.bike.server.europe.EuropeSalesMapper europeSales;
    private final PiMapper pis;
    private final PiSeriesMapper series;
    private final OrderMapper orders;
    private final OrderReservationMapper reservations;
    private final PiBusinessMapper warehouses;
    private final ObjectMapper json;

    public PiOrderBindingServiceImpl(PiMapper pis, PiSeriesMapper series, OrderMapper orders,
            OrderReservationMapper reservations, PiBusinessMapper warehouses, ObjectMapper json) {
        this.pis = pis;
        this.series = series;
        this.orders = orders;
        this.reservations = reservations;
        this.warehouses = warehouses;
        this.json = json;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireConfirmableBinding(PiView pi) {
        List<Long> orderIds = series.orderIds(pi.getId());
        requireSourceLink(pi, orderIds);
        if (orderIds.isEmpty()) {
            // 旧草稿仍可编辑；只有明确选择无原订单的新业务，才能进入收款后建单流程。
            PiDocumentSnapshot document = document(pi);
            if (document == null || document.business() == null
                    || !"NEW_BUSINESS".equals(document.business().orderSource())) {
                fail("PI_ORDER_SOURCE_REQUIRED", "请先关联来源订单；确无原订单的新业务，请在编辑草稿时明确选择无原订单的新业务");
            }
            return;
        }
        requireConsistentFulfillment(pi);
        requireWarehouseCapacity(pi);
        if (pi.getPreviousRevisionId() == null) {
            for (long orderId : orderIds) {
                var order = orders.selectForUpdate(orderId);
                if (!Set.of("DRAFT", "PENDING", "CONFIRMED").contains(order.getStatus()) || order.getShippedQty() > 0)
                    fail("PI_ORDER_STATUS_INVALID", "来源订单 " + order.getOrderNo() + " 已关闭或已有出库，不能确认首次PI");
                if (reservations.expiredForOrder(orderId) > 0)
                    fail("ORDER_RESERVATION_EXPIRED", "来源订单 " + order.getOrderNo() + " 占用已到期或释放，请先重新办理占用");
            }
        }
    }

    /** 经办人已为订单确定销售类型时，PI 的销售入口须与之一致；历史待选订单沿用原关联。 */
    private void requireMatchingSalesType(PiView pi, com.bike.server.order.SalesOrderView order) {
        if (order.getSelectedSalesType() == null) return;
        PiDocumentSnapshot document = document(pi);
        var business = document == null ? null : document.business();
        // 尚未填写出货仓与出货属性的早期草稿无法判断销售类型，确认前另有业务条款校验。
        if (order.getSelectedSalesChannel() != null) {
            order.getSelectedSalesChannel().requireMatchingPi(com.bike.server.order.SalesType.ofPi(pi.getTradeType(),
                    business == null ? null : business.salesChannel(), business == null ? null : business.domesticShipment()), pi.getTradeType());
            return;
        }
        if (business == null) return;
        String expected = com.bike.server.order.SalesType.ofPi(pi.getTradeType(), business.salesChannel(), business.domesticShipment());
        if (!expected.equals(order.getSelectedSalesType()))
            fail("PI_ORDER_SALES_TYPE_MISMATCH", "来源订单 " + order.getOrderNo() + " 已确定为「"
                    + com.bike.server.order.SalesType.label(order.getSelectedSalesType()) + "」，请在对应菜单办理");
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireConsistentFulfillment(PiView pi) {
        List<Long> orderIds = series.orderIds(pi.getId());
        requireSourceLink(pi, orderIds);
        if (orderIds.isEmpty()) fail("PI_ORDER_LINK_REQUIRED", "PI尚未关联履约订单，请先完成收款库存占用流程");
        for (long orderId : orderIds) {
            if(europeSales!=null && europeSales.selectFactoryOrderForSalesOrder(orderId)!=null)
                fail("PI_FACTORY_ORDER_CONFLICT","销售订单已用于工厂直签业务，不能重复关联 PI");
            var order = orders.selectForUpdate(orderId);
            if (order == null) fail("ORDER_NOT_FOUND", "PI关联的履约订单不存在");
            if (!Objects.equals(order.getCustomerId(), pi.getCustomerId()))
                fail("PI_ORDER_CUSTOMER_MISMATCH", "PI与来源订单 " + order.getOrderNo() + " 的客户不一致");
            if (!Objects.equals(order.getAgentId(), pi.getAgentId()))
                fail("PI_ORDER_AGENT_MISMATCH", "PI与来源订单 " + order.getOrderNo() + " 的所属客户不一致，请以原订单为准");
            requireMatchingSalesType(pi, order);
        }
        Map<Long, Long> expected = new TreeMap<>(), actual = new TreeMap<>();
        for (var item : pis.selectItems(pi.getId())) expected.merge(item.getSkuId(), (long) item.getQuantity(), Long::sum);
        for (var line : series.fulfillment(pi.getId())) {
            long quantity = (long) line.shippedQty() + line.remainingQty();
            if (line.remainingQty() < 0) fail("PI_ORDER_ITEMS_MISMATCH", "履约订单剩余数量异常，请先核对");
            if (quantity == 0) continue;
            if (line.skuId() == null) fail("PI_ORDER_SKU_REQUIRED", "来源订单 " + line.orderNo() + " 缺少精确SKU，须先补齐履约明细");
            actual.merge(line.skuId(), quantity, Long::sum);
        }
        if (expected.isEmpty() || !expected.equals(actual))
            fail("PI_ORDER_ITEMS_MISMATCH", "PI的SKU及数量与关联订单不一致，请以原订单明细为准");
    }

    private void requireSourceLink(PiView pi, List<Long> orderIds) {
        if (pi.getSourceOrderId() != null && !orderIds.contains(pi.getSourceOrderId()))
            fail("PI_ORDER_LINK_REQUIRED", "PI来源订单尚未建立完整履约关联，请先核对单据关联");
    }

    private void requireWarehouseCapacity(PiView pi) {
        var document = document(pi);
        if (document == null || document.business() == null || document.business().warehouseId() == null) return;
        long warehouseId = document.business().warehouseId();
        Map<Long, Long> remaining = new TreeMap<>();
        for (var line : series.fulfillment(pi.getId()))
            if (line.remainingQty() > 0) remaining.merge(line.skuId(), (long) line.remainingQty(), Long::sum);
        requireStockForWarehouse(warehouseId, remaining, Objects.requireNonNullElse(pi.getSeriesId(), 0L));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireStockForWarehouse(long warehouseId, Map<Long, Long> remaining, long excludedSeriesId) {
        if (remaining.isEmpty()) return;
        var stock = warehouses.selectWarehouseSkuStock(List.copyOf(remaining.keySet()), excludedSeriesId);
        var byWarehouse = stock.stream().collect(java.util.stream.Collectors.groupingBy(
                PiWarehouseSkuStock::warehouseId, java.util.LinkedHashMap::new, java.util.stream.Collectors.toList()));
        var selected = byWarehouse.getOrDefault(warehouseId, List.of());
        if (selected.size() != remaining.size()) {
            fail("PI_WAREHOUSE_STOCK_SHORTAGE", "出库仓库或来源 SKU 资料不完整，请重新核对草稿");
        }
        for (var row : selected) {
            long needed = remaining.get(row.skuId());
            if (row.getAvailableQty() >= needed) continue;
            var alternatives = byWarehouse.values().stream()
                    .filter(rows -> rows.size() == remaining.size() && "ENABLED".equals(rows.getFirst().warehouseStatus())
                            && rows.stream().allMatch(item -> item.getAvailableQty() >= remaining.get(item.skuId())))
                    .map(rows -> rows.getFirst().warehouseName()).toList();
            String advice = alternatives.isEmpty() ? "目前没有可满足整单的启用仓库"
                    : "可满足整单的仓库：" + String.join("、", alternatives);
            fail("PI_WAREHOUSE_STOCK_SHORTAGE", "%s 的 SKU %s 待发 %d 台，可用 %d 台（在库 %d 台，质量隔离 %d 台，其他 PI 占用 %d 台）。%s"
                    .formatted(row.warehouseName(), row.skuCode(), needed, row.getAvailableQty(),
                            row.physicalQty(), row.quarantinedQty(), row.reservedQty(), advice));
        }
    }

    private PiDocumentSnapshot document(PiView pi) {
        try {
            return pi.getDocumentJson() == null ? null : json.readValue(pi.getDocumentJson(), PiDocumentSnapshot.class);
        } catch (JsonProcessingException error) {
            throw new IllegalStateException("PI业务来源资料读取失败，piId=" + pi.getId(), error);
        }
    }

    private static void fail(String code, String message) { throw new BusinessException(code, message); }
}
