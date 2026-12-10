package com.bike.server.order;

import com.bike.server.common.BusinessException;
import com.bike.server.common.CurrentOperator;
import com.bike.server.common.PageResponse;
import com.bike.server.production.ProductionGuard;
import java.util.HashMap;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OrderServiceImpl implements OrderService {
    @org.springframework.beans.factory.annotation.Autowired private com.bike.server.common.CustomerScopeAccess customerScope;
    @Autowired private com.bike.server.pi.PiWorkflowService piWorkflow;
    private final OrderMapper orderMapper;
    @Autowired private com.bike.server.pi.PiPurchaseContractService purchaseContracts;
    @Autowired private OrderContractMapper contractLinks;
    @Autowired private ProductionGuard guard;
    @Autowired private OrderInventoryGuard inventoryGuard;
    @Autowired private OrderReservationCoordinator reservations;
    @Autowired private DomesticSkuOrderMapper domesticSkuOrders;

    public OrderServiceImpl(OrderMapper orderMapper) { this.orderMapper = orderMapper; }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResponse<SalesOrderView> list(String keyword, String status, String salesTypes, long page, long pageSize) {
        requireOrderRead();
        customerScope.lockForBusiness();
        long p = Math.max(1, page), size = Math.min(100, Math.max(1, pageSize));
        String normalized = keyword == null || keyword.isBlank() ? null : keyword.trim();
        Long agentId = CurrentOperator.hasRole("WEB_AGENT") ? CurrentOperator.agentId() : null;
        if (CurrentOperator.hasRole("WEB_AGENT") && agentId == null) {
            throw new BusinessException("AGENT_NOT_BOUND", "当前账号未绑定所属客户");
        }
        var types = SalesType.filter(salesTypes);
        var completedPiIds = status != null && status.contains("FULFILLMENT_")
                ? piWorkflow.listCompletedOrderPiIds(agentId, normalized) : java.util.List.<Long>of();
        var records = orderMapper.selectPage(normalized, status, agentId, types, (p - 1) * size, size, completedPiIds);
        if (!canReadOrderOperations()) records.forEach(order -> order.setTransportRemark(null));
        records.forEach(OrderServiceImpl::redactReservationForAgent);
        return new PageResponse<>(records, p, size, orderMapper.count(normalized, status, agentId, types, completedPiIds));
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public SalesOrderView get(long id) {
        requireOrderRead();
        SalesOrderView order = orderMapper.selectById(id);
        if (order == null) throw new BusinessException("ORDER_NOT_FOUND", "订单不存在");
        checkAgentScope(order);
        return enrichDetails(order);
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public SalesOrderView getByNo(String orderNo) {
        requireOrderRead();
        if (orderNo == null || orderNo.isBlank()) throw new BusinessException("ORDER_INVALID", "订单号不能为空");
        SalesOrderView order = orderMapper.selectByNo(orderNo.trim());
        if (order == null) throw new BusinessException("ORDER_NOT_FOUND", "订单不存在");
        checkAgentScope(order);
        return enrichDetails(order);
    }

    @Override
    @Transactional
    public SalesOrderView create(SalesOrderCreateRequest request) {
        requireWrite();
        validateReferences(request);
        if (request.transportArrangement() != null || request.transportRemark() != null) {
            requireDomesticTransport(request.salesType());
            OrderTransportRequest.validateArrangement(request.transportArrangement());
        }
        String no = "SO" + UUID.randomUUID().toString().replace("-", "").substring(0, 14).toUpperCase();
        Long operatorId = CurrentOperator.id();
        if (orderMapper.insertOrder(no, request, operatorId) != 1 || orderMapper.insertItem(no, request) != 1) {
            throw new BusinessException("ORDER_CREATE_FAILED", "订单创建失败");
        }
        orderMapper.insertOperationLog("ORDER_CREATE", no, "创建订单", operatorId, CurrentOperator.username(),
                null, "DRAFT", CurrentOperator.clientIp(), request.remark());
        return orderMapper.selectByNo(no);
    }

    @Override
    @Transactional
    public SalesOrderView updateTransport(long id, OrderTransportRequest request) {
        requireWrite();
        String arrangement = OrderTransportRequest.validateArrangement(request.transportArrangement());
        String remark = request.transportRemark();
        SalesOrderView order = orderMapper.selectForUpdate(id);
        if (order == null) throw new BusinessException("ORDER_NOT_FOUND", "订单不存在");
        checkAgentScope(order);
        requireDomesticTransport(order.getSalesType());
        if (Set.of("CANCELLED", "CLOSED").contains(order.getStatus())) {
            throw new BusinessException("INVALID_STATUS_TRANSITION", "已作废或关闭的订单不能修改运输信息");
        }
        if (Objects.equals(arrangement, order.getTransportArrangement()) && Objects.equals(remark, order.getTransportRemark())) {
            return enrichDetails(order);
        }
        if (orderMapper.updateTransport(id, arrangement, remark) != 1) {
            throw new BusinessException("ORDER_UPDATE_FAILED", "运输信息保存失败");
        }
        orderMapper.insertOperationLog("ORDER_UPDATE", order.getOrderNo(), "更新运输信息", CurrentOperator.id(),
                CurrentOperator.username(), order.getStatus(), order.getStatus(), CurrentOperator.clientIp(), arrangement);
        return enrichDetails(orderMapper.selectById(id));
    }

    @Override
    @Transactional
    public SalesOrderView assignSalesType(long id, String salesType) {
        requireWrite();
        String selected = SalesType.require(salesType);
        orderMapper.selectForUpdate(id);
        SalesOrderView order = get(id);
        if (Set.of("CANCELLED", "CLOSED").contains(order.getStatus())) {
            throw new BusinessException("INVALID_STATUS_TRANSITION", "已作废或关闭的订单不能选择销售类型");
        }
        if (order.getSalesType() != null) {
            if (selected.equals(order.getSalesType())) return order;
            throw new BusinessException("ORDER_SALES_TYPE_LOCKED", "本订单已确定为「" + SalesType.label(order.getSalesType()) + "」，不能修改销售类型");
        }
        if (orderMapper.assignSalesType(id, selected) != 1) {
            throw new BusinessException("ORDER_SALES_TYPE_LOCKED", "订单销售类型已被他人确定，请刷新后核对");
        }
        orderMapper.insertOperationLog("ORDER_UPDATE", order.getOrderNo(), "确定销售类型", CurrentOperator.id(),
                CurrentOperator.username(), order.getStatus(), order.getStatus(), CurrentOperator.clientIp(), SalesType.label(selected));
        return get(id);
    }

    @Override
    @Transactional
    public SalesOrderView confirmSalesChannel(long id, OrderSalesChannel channel) {
        requireWrite();
        SalesOrderView order = orderMapper.selectForUpdate(id);
        if (order == null) throw new BusinessException("ORDER_NOT_FOUND", "订单不存在");
        checkAgentScope(order);
        if (channel == null) throw new BusinessException("ORDER_CHANNEL_REQUIRED", "请选择销售渠道");
        if (channel == order.getSelectedSalesChannel()) return enrichDetails(order);
        enrichDetails(order);
        if (!order.isRequiresChannelSelection() || orderMapper.updateSalesChannel(id, channel, channel.salesType()) != 1) {
            throw new BusinessException("ORDER_SALES_TYPE_LOCKED", "订单渠道或关联单据已变化，请刷新核对");
        }
        orderMapper.insertOperationLog("ORDER_UPDATE", order.getOrderNo(), "确定销售渠道", CurrentOperator.id(),
                CurrentOperator.username(), order.getStatus(), order.getStatus(), CurrentOperator.clientIp(), channel.label());
        return get(id);
    }

    private boolean requiresChannelSelection(SalesOrderView order) {
        if (order.getSelectedSalesChannel() != null || "CANCELLED".equals(order.getStatus()) || "CLOSED".equals(order.getStatus())) return false;
        if (order.getSalesType() == null) return true;
        // 旧版客户单可能只保存了“欧洲”大类；尚未办理单据时允许重新选择完整渠道。
        return SalesType.EUROPE.equals(order.getSelectedSalesType()) && "PENDING".equals(order.getStatus())
                && order.getShippedQty() == 0 && !Boolean.TRUE.equals(order.getHasLinkedPi())
                && order.getPurchaseContractNo() == null && orderMapper.isCustomerOrderWithoutFactoryLink(order.getId());
    }

    @Override
    @Transactional
    public SalesOrderView update(long id, SalesOrderCreateRequest request) {
        requireWrite();
        if (guard != null) guard.lock();
        orderMapper.selectForUpdate(id);
        if (inventoryGuard != null) inventoryGuard.requireEditable(id);
        SalesOrderView current = get(id);
        if (!Set.of("DRAFT", "PENDING").contains(current.getStatus())) {
            throw new BusinessException("INVALID_STATUS_TRANSITION", "只有草稿或待确认订单可编辑");
        }
        if (current.getShippedQty() > request.orderQty()) {
            throw new BusinessException("ORDER_QTY_INVALID", "订单数量不能小于已出库数量");
        }
        validateReferences(request);
        if (orderMapper.updateOrder(id, request) != 1 || orderMapper.updateItem(id, request) != 1) {
            throw new BusinessException("ORDER_UPDATE_FAILED", "订单更新失败");
        }
        orderMapper.insertOperationLog("ORDER_UPDATE", current.getOrderNo(), "更新订单", CurrentOperator.id(),
                CurrentOperator.username(), current.getStatus(), current.getStatus(), CurrentOperator.clientIp(), request.remark());
        return get(id);
    }

    @Override
    @Transactional
    public SalesOrderView confirm(long id) {
        requireWrite();
        if (guard != null) guard.lock();
        orderMapper.selectForUpdate(id);
        if (inventoryGuard != null) inventoryGuard.requireConfirmable(id);
        SalesOrderView order = get(id);
        if (!Set.of("DRAFT", "PENDING").contains(order.getStatus())) {
            throw new BusinessException("INVALID_STATUS_TRANSITION", "订单当前不可确认");
        }
        if (order.getSalesType() == null) {
            throw new BusinessException("ORDER_SALES_TYPE_REQUIRED", "请先在订单办理中选择销售类型（内销购销合同、外销 PI 或欧洲 PI）后再确认");
        }
        if (orderMapper.updateStatus(id, "CONFIRMED") != 1) throw new BusinessException("ORDER_UPDATE_FAILED", "订单确认失败");
        orderMapper.insertOperationLog("ORDER_UPDATE", order.getOrderNo(), "确认订单", CurrentOperator.id(),
                CurrentOperator.username(), order.getStatus(), "CONFIRMED", CurrentOperator.clientIp(), null);
        return get(id);
    }

    @Override
    @Transactional
    public SalesOrderView cancel(long id, String reason) {
        requireWrite();
        String normalizedReason = reason == null || reason.isBlank() ? "业务作废" : reason.trim();
        if (normalizedReason.length() > 500) throw new BusinessException("INVALID_PARAMETER", "作废原因长度不能超过 500");
        if (guard != null) guard.lock();
        orderMapper.selectForUpdate(id);
        SalesOrderView order = get(id);
        if (Set.of("SHIPPED", "PARTIAL_SHIPPED", "CLOSED").contains(order.getStatus())) {
            throw new BusinessException("INVALID_STATUS_TRANSITION", "已有出库记录的订单不可直接作废");
        }
        if (reservations != null) reservations.release(id, "取消订单：" + normalizedReason);
        if (orderMapper.updateStatus(id, "CANCELLED") != 1) throw new BusinessException("ORDER_UPDATE_FAILED", "订单作废失败");
        orderMapper.insertOperationLog("ORDER_UPDATE", order.getOrderNo(), "作废订单", CurrentOperator.id(),
                CurrentOperator.username(), order.getStatus(), "CANCELLED", CurrentOperator.clientIp(), normalizedReason);
        return get(id);
    }

    private static void requireWrite() {
        CurrentOperator.requireInternalWebAccess();
        CurrentOperator.requirePermission("ORDER_WRITE");
    }

    private static void requireOrderRead() {
        CurrentOperator.requireAnyPermission("ORDER_READ", "STOCK_OUT_OPERATE");
        if (CurrentOperator.hasRole("PDA_OPERATOR")) CurrentOperator.requireWorkstation("STOCK_OUT");
    }

    private void checkAgentScope(SalesOrderView order) {
        customerScope.requireCustomer(order.getCustomerId());
        if (CurrentOperator.hasRole("WEB_AGENT") && !Objects.equals(CurrentOperator.agentId(), order.getAgentId())) {
            throw new BusinessException("FORBIDDEN", "无权访问其他客户订单");
        }
    }

    public static void redactReservationForAgent(SalesOrderView order) {
        if (!CurrentOperator.hasRole("WEB_AGENT")) return;
        order.setPurchaseContractParty(null);
        order.setPurchaseContractNo(null);
        order.setTransportRemark(null);
        order.setReservationHoldMode(null);
        order.setReservationHeldAt(null);
        order.setReservationExpiresAt(null);
        if (Set.of("PAID_HELD", "CREDIT_HELD", "TIMED_ACTIVE").contains(Objects.toString(order.getReservationStatus(), ""))) {
            order.setReservationStatus("ACTIVE");
        }
    }

    private void validateReferences(SalesOrderCreateRequest request) {
        customerScope.requireCustomer(request.customerId());
        if (orderMapper.countEnabledCustomer(request.customerId()) != 1) throw new BusinessException("CUSTOMER_NOT_FOUND", "客户不存在或已停用");
        if (orderMapper.countEnabledModel(request.modelId()) != 1) throw new BusinessException("MODEL_NOT_FOUND", "车型不存在或已停用");
        if (request.agentId() != null && orderMapper.countEnabledAgent(request.agentId()) != 1) {
            throw new BusinessException("AGENT_NOT_FOUND", "客户不存在或已停用");
        }
    }

    private SalesOrderView enrichDetails(SalesOrderView order) {
        if (order.isSkuDetailOrder()) {
            order.setSkuLines(domesticSkuOrders.selectLines(order.getId()));
            if (canReadOrderOperations()
                    && (CurrentOperator.hasPermission("AGENT_INVENTORY_READ") || CurrentOperator.hasPermission("AGENT_LOCK_WRITE"))) {
                order.setLockSources(domesticSkuOrders.selectSources(order.getId()));
            }
        }
        if (contractLinks != null) order.setHasLinkedPi(contractLinks.existsPiForOrder(order.getId()));
        order.setShippedVehicles(orderMapper.selectShippedVehicles(order.getId()));
        if (SalesType.DOMESTIC.equals(order.getSalesType()) && !order.getShippedVehicles().isEmpty() && canReadOrderOperations()) {
            var notes = new HashMap<String, String>();
            for (OrderDispatchNote note : orderMapper.selectDispatchNotes(order.getId())) {
                notes.put(note.stockOutNo(), note.remark());
            }
            order.setDispatchNotes(notes);
        }
        if (!canReadOrderOperations()) order.setTransportRemark(null);
        if ("SHIPPED".equals(order.getStatus()) && canReadOrderOperations()) {
            order.setOperations(orderMapper.selectOrderOperations(order.getId(), order.getOrderNo()));
        }
        if (!CurrentOperator.hasRole("WEB_AGENT") && purchaseContracts != null) {
            var contract = purchaseContracts.findForOrder(order.getId());
            if (contract != null) {
                order.setPurchaseContractParty(contract.purchaseContractParty());
                order.setPurchaseContractNo(contract.purchaseContractNo());
            }
        }
        order.setRequiresChannelSelection(requiresChannelSelection(order));
        redactReservationForAgent(order);
        return order;
    }

    private static void requireDomesticTransport(String salesType) {
        if (!SalesType.DOMESTIC.equals(salesType)) {
            throw new BusinessException("ORDER_TRANSPORT_DOMESTIC_ONLY", "仅国内内销订单可登记运输信息");
        }
    }

    private static boolean canReadOrderOperations() {
        return (CurrentOperator.hasPermission("ORDER_READ") || CurrentOperator.hasRole("SUPER_ADMIN"))
                && !CurrentOperator.hasRole("WEB_AGENT")
                && !CurrentOperator.hasRole("WEB_CUSTOMER")
                && !CurrentOperator.hasRole("PDA_OPERATOR");
    }
}
