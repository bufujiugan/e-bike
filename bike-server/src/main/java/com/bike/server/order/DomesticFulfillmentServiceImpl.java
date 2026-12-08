package com.bike.server.order;

import com.bike.server.common.BusinessException;
import com.bike.server.common.BusinessUploadValidator;
import com.bike.server.common.CurrentOperator;
import com.bike.server.common.CustomerScopeAccess;
import com.bike.server.common.FinancialAuditAccess;
import com.bike.server.files.FileUploadJournal;
import com.bike.server.production.ProductionFileStore;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

@Service
public class DomesticFulfillmentServiceImpl implements DomesticFulfillmentService {
    private final OrderMapper orders;
    private final DomesticFulfillmentMapper fulfillment;
    private final CustomerScopeAccess customerScope;
    private final BusinessUploadValidator validator;
    private final ProductionFileStore storage;

    public DomesticFulfillmentServiceImpl(OrderMapper orders, DomesticFulfillmentMapper fulfillment,
            CustomerScopeAccess customerScope, BusinessUploadValidator validator, ProductionFileStore storage) {
        this.orders = orders;
        this.fulfillment = fulfillment;
        this.customerScope = customerScope;
        this.validator = validator;
        this.storage = storage;
    }

    @Override
    @Transactional(readOnly = true)
    public Workflow getWorkflow(long orderId) {
        return workflow(requireOrder(orderId, false));
    }

    private Workflow workflow(SalesOrderView order) {
        long orderId = order.getId();
        var waybills = fulfillment.listWaybills(orderId);
        var receipts = fulfillment.listReceipts(orderId);
        var steps = progress(order, Set.copyOf(fulfillment.listCompletedSteps(orderId)), !receipts.isEmpty(), !waybills.isEmpty());
        // 业务员可补交水单，凭证原件只对上传人和具备财务查阅权限的员工展示。
        var visibleReceipts = receipts.stream().filter(row -> canReadReceipt(row.createdBy())).toList();
        return new Workflow(steps, waybills, visibleReceipts);
    }

    static List<Step> progress(SalesOrderView order, Set<String> recorded, boolean hasReceipt, boolean hasWaybill) {
        boolean dispatched = order.getOrderQty() > 0 && order.getShippedQty() == order.getOrderQty();
        boolean confirmed = dispatched || Set.of("CONFIRMED", "PARTIAL_SHIPPED", "SHIPPED").contains(order.getStatus());
        boolean inventoryReady = dispatched || Set.of("TIMED_ACTIVE","PAID_HELD","CREDIT_HELD","FULFILLED").contains(
                java.util.Objects.toString(order.getReservationStatus(), ""));
        var steps = new ArrayList<Step>();
        steps.add(new Step("CREATED", "建立内销订单", true, false));
        steps.add(new Step("CONFIRMED", "核对购销合同并确认订单", confirmed, false));
        steps.add(new Step("RECEIPT", "提交收款水单", hasReceipt, false));
        // 历史直接建单可能没有预留行，允许经办人核对可发库存；过期或已释放的预留不能人工覆盖。
        boolean manualInventory = "NONE".equals(order.getReservationStatus());
        boolean inventoryChecked = inventoryReady || manualInventory && recorded.contains("INVENTORY");
        steps.add(new Step("INVENTORY", "核对可发库存", inventoryChecked, !inventoryChecked && confirmed && manualInventory));
        steps.add(manual("DISPATCH_SHEET", "发送发货通知", confirmed, recorded));
        steps.add(manual("PREPARED", "确认备货完成", confirmed, recorded));
        steps.add(new Step("TRANSPORT", "登记运输安排", order.getTransportArrangement() != null, false));
        steps.add(new Step("DISPATCHED", "完成实际出库", dispatched, false));
        steps.add(new Step("TRACKING", "登记快递单号", hasWaybill, false));
        steps.add(manual("RECEIVED", "确认全部货物送达", dispatched && hasWaybill, recorded));
        steps.add(manual("SETTLED", "核对收款结清", hasReceipt, recorded));
        steps.add(manual("CASE_CLOSED", "履约结案", steps.stream().allMatch(Step::completed), recorded));
        return steps;
    }

    private static Step manual(String code, String title, boolean ready, Set<String> recorded) {
        return new Step(code, title, ready && recorded.contains(code), ready && !recorded.contains(code));
    }

    @Override
    @Transactional
    public void confirmStep(long orderId, String stepCode) {
        var order = requireOrder(orderId, true);
        if ("SETTLED".equals(stepCode)) CurrentOperator.requirePermission("PI_PAYMENT_CONFIRM");
        else CurrentOperator.requirePermission("ORDER_WRITE");
        var step = workflow(order).steps().stream().filter(item -> item.code().equals(stepCode)).findFirst()
                .orElseThrow(() -> new BusinessException("ORDER_STEP_INVALID", "内销履约步骤不存在"));
        if (step.completed()) return;
        if (!step.canConfirm()) throw new BusinessException("ORDER_STEP_NOT_READY", "请先完成对应业务记录，再确认此步骤");
        fulfillment.insertStep(orderId, stepCode, CurrentOperator.id());
        audit(order, step.title());
    }

    @Override
    @Transactional
    public void registerWaybill(long orderId, Waybill waybill) {
        CurrentOperator.requirePermission("ORDER_WRITE");
        var order = requireOrder(orderId, true);
        var normalized = new Waybill(waybill.carrier().strip(), waybill.trackingNo().strip());
        if (fulfillment.listWaybills(orderId).stream().anyMatch(row -> row.carrier().equalsIgnoreCase(normalized.carrier())
                && row.trackingNo().equalsIgnoreCase(normalized.trackingNo()))) return;
        fulfillment.insertWaybill(orderId, normalized, CurrentOperator.id());
        audit(order, "登记快递单号");
    }

    @Override
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public void uploadReceipt(long orderId, MultipartFile file) throws IOException {
        CurrentOperator.requireAnyPermission("ORDER_WRITE", "PI_PAYMENT_CONFIRM");
        requireOrder(orderId, false);
        try (var prepared = validator.prepare(file)) {
            var order = requireOrder(orderId, true);
            if (fulfillment.existsReceipt(orderId, prepared.sha256())) return;
            String receiptId = UUID.randomUUID().toString();
            String key = storage.key("domestic-receipt-" + receiptId + "." + prepared.extension());
            // 上传日志在提交前核验绑定，事务回滚后沿用统一附件核对机制。
            try (var stream = Files.newInputStream(prepared.path())) {
                storage.write(key, stream, prepared.size(), prepared.contentType(), new FileUploadJournal.Context(
                        "DOMESTIC_RECEIPT", Long.toString(orderId), prepared.fileName(), prepared.sha256()));
            }
            storage.verify(key, prepared.size(), prepared.sha256());
            fulfillment.insertReceipt(orderId, receiptId, key, prepared.sha256());
            audit(order, "上传内销水单");
        }
    }

    @Override
    @Transactional(readOnly = true)
    public Download downloadReceipt(long orderId, String receiptId) {
        requireOrder(orderId, false);
        var receipt = fulfillment.selectReceipt(orderId, receiptId);
        if (receipt == null || !canReadReceipt(receipt.createdBy()))
            throw new BusinessException("ATTACHMENT_NOT_FOUND", "水单不存在或无权查看");
        if (!receipt.objectKey().matches("(?:local:|cos:production/)domestic-receipt-" + java.util.regex.Pattern.quote(receiptId)
                + "\\.(?:jpg|jpeg|png|webp|pdf|xlsx)"))
            throw new BusinessException("ATTACHMENT_STORAGE_INVALID", "水单存储信息不合法");
        byte[] bytes = BusinessUploadValidator.verifiedBytes(storage.read(receipt.objectKey()), receipt.fileSize(),
                receipt.sha256(), receipt.contentType());
        return new Download(receipt.fileName(), receipt.contentType(), bytes);
    }

    private static boolean canReadReceipt(long uploader) {
        return FinancialAuditAccess.allowed() || CurrentOperator.id() == uploader;
    }

    private SalesOrderView requireOrder(long orderId, boolean forUpdate) {
        CurrentOperator.requireInternalWebAccess();
        CurrentOperator.requirePermission("ORDER_READ");
        customerScope.lockForBusiness();
        var order = forUpdate ? orders.selectForUpdate(orderId) : orders.selectById(orderId);
        if (order == null) throw new BusinessException("ORDER_NOT_FOUND", "订单不存在");
        customerScope.requireCustomer(order.getCustomerId());
        if (!SalesType.DOMESTIC.equals(order.getSalesType()))
            throw new BusinessException("ORDER_FULFILLMENT_DOMESTIC_ONLY", "仅国内内销订单可办理此流程");
        if (forUpdate && Set.of("CANCELLED", "CLOSED").contains(order.getStatus()))
            throw new BusinessException("INVALID_STATUS_TRANSITION", "已作废或关闭的订单不能修改履约资料");
        return order;
    }

    private void audit(SalesOrderView order, String action) {
        orders.insertOperationLog("ORDER_UPDATE", order.getOrderNo(), action, CurrentOperator.id(),
                CurrentOperator.username(), order.getStatus(), order.getStatus(), CurrentOperator.clientIp(), null);
    }
}
