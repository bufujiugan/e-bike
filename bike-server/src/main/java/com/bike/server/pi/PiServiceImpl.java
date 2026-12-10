package com.bike.server.pi;

import com.bike.server.common.BusinessException;
import com.bike.server.common.CurrentOperator;
import com.bike.server.common.OperationLogMapper;
import com.bike.server.common.PageResponse;
import com.bike.server.order.OrderReservationCoordinator;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Validator;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PiServiceImpl implements PiService {
    @org.springframework.beans.factory.annotation.Autowired private com.bike.server.europe.EuropeSalesMapper europeSales;
    @org.springframework.beans.factory.annotation.Autowired private PiFulfillmentProfileService fulfillmentProfiles;
    @org.springframework.beans.factory.annotation.Autowired private com.bike.server.common.CustomerScopeAccess customerScope;
    private static final BigDecimal ZERO = new BigDecimal("0.00");
    private static final BigDecimal MAX_MONEY = new BigDecimal("9999999999999999.99");
    private static final Set<String> PUBLISHED = Set.of("CONFIRMED", "RELEASED");
    private static final Set<String> PI_STATUSES = Set.of("DRAFT", "CONFIRMED", "RELEASED", "CANCELLED", "SUPERSEDED");
    private static final Set<String> PAYMENT_STATUSES = Set.of("UNPAID", "PARTIAL", "DEPOSIT_MET", "PAID");
    @org.springframework.beans.factory.annotation.Autowired private PiBusinessService business;
    @org.springframework.beans.factory.annotation.Autowired private PiWorkflowService workflow;
    private final PiMapper mapper;
    private final PiDocumentService documents;
    private final OperationLogMapper logs;
    private final ObjectMapper json;
    private final Validator validator;
    private final OrderReservationCoordinator reservations;
    @org.springframework.beans.factory.annotation.Autowired private com.bike.server.stock.SkuInventoryMapper skuInventory;
    @org.springframework.beans.factory.annotation.Autowired private PiSeriesMapper series;
    @org.springframework.beans.factory.annotation.Autowired private PiDispatchMapper dispatch;
    @org.springframework.beans.factory.annotation.Autowired private PiPurchaseContractService purchaseContracts;
    @org.springframework.beans.factory.annotation.Autowired private PiLogisticsService logisticsService;
    @org.springframework.beans.factory.annotation.Autowired private PiLogisticsMapper logisticsMapper;
    @org.springframework.beans.factory.annotation.Autowired private com.bike.server.order.OrderMapper fulfillmentOrders;
    @org.springframework.beans.factory.annotation.Autowired private com.bike.server.order.OrderInventoryGuard orderInventoryGuard;
    @org.springframework.beans.factory.annotation.Autowired private PiTemplateService templates;
    @org.springframework.beans.factory.annotation.Autowired private PiExportArchive archives;
    @org.springframework.beans.factory.annotation.Autowired private PiImageService images;
    @org.springframework.beans.factory.annotation.Autowired private PiCustomerSnapshotService customerSnapshots;
    @org.springframework.beans.factory.annotation.Autowired private PiQuantityService quantityRevisions;
    @org.springframework.beans.factory.annotation.Autowired private PiOrderBindingService orderBinding;

    public PiServiceImpl(PiMapper mapper, PiDocumentService documents, OperationLogMapper logs,
            ObjectMapper json, Validator validator, OrderReservationCoordinator reservations) {
        this.mapper = mapper;
        this.documents = documents;
        this.logs = logs;
        this.json = json;
        this.validator = validator;
        this.reservations = reservations;
    }

    @Override
    public PiOptionsView options(String keyword) {
        requireInternal("PI_WRITE");
        customerScope.lockForBusiness();
        String query = normalize(keyword);
        var orderOptions=mapper.selectOrderOptions(query);
        if(series!=null) orderOptions=orderOptions.stream().filter(order->series.currentPiForOrder(((Number)order.get("id")).longValue())==null).toList();
        return new PiOptionsView(mapper.selectCustomerOptions(query), mapper.selectAgentOptions(query),
                mapper.selectSkuOptions(query), orderOptions, business==null?List.of():business.warehouses());
    }

    @Override
    public PageResponse<PiView> list(String keyword, String status, long page, long pageSize) {
        return listByWarehouse(keyword, status, null, page, pageSize);
    }

    @org.springframework.beans.factory.annotation.Autowired private PiBusinessMapper warehouseStock;

    @Override
    public List<PiWarehouseSkuStock> listWarehouseSkuStock(List<Long> skuIds, Long piId) {
        requireInternal("PI_WRITE");
        if (skuIds == null || skuIds.isEmpty() || skuIds.size() > 100
                || skuIds.stream().anyMatch(id -> id == null || id <= 0)) {
            fail("INVALID_PARAMETER", "请选择 1 至 100 个有效 SKU");
        }
        // 编辑历史草稿时只排除本单系列，不能让前端指定任意系列跳过占用。
        Long seriesId = piId == null ? null : require(piId).getSeriesId();
        return warehouseStock.selectWarehouseSkuStock(skuIds.stream().distinct().toList(),
                Objects.requireNonNullElse(seriesId, 0L));
    }

    @Override
    public List<Map<String, Object>> listWarehouseOptions() {
        requireInternal("PI_READ");
        return mapper.selectWarehouseOptions();
    }

    @Override
    public PageResponse<PiView> listByWarehouse(String keyword, String status, Long warehouseId, long page, long pageSize) {
        requireRead();
        if (warehouseId != null && warehouseId <= 0) fail("INVALID_PARAMETER", "请选择有效的出库仓库");
        customerScope.lockForBusiness();
        long p = Math.min(10_000_000, Math.max(1, page));
        long size = Math.min(100, Math.max(1, pageSize));
        Long agent = CurrentOperator.hasRole("WEB_AGENT") ? agentId() : null;
        String query = normalize(keyword), state = upper(status);
        List<PiView> records = warehouseId == null
                ? mapper.selectPage(query, state, agent, (p - 1) * size, size)
                : mapper.selectPageByWarehouse(query, state, agent, warehouseId, (p - 1) * size, size);
        records.forEach(pi -> { enrichFulfillment(pi); redactFinance(pi); });
        return new PageResponse<>(records,
                p, size, warehouseId == null ? mapper.count(query, state, agent)
                        : mapper.countByWarehouse(query, state, agent, warehouseId));
    }

    @Override
    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public PageResponse<PiView> search(String keyword, String status, Long warehouseId, String tradeType,
            String salesChannel, PiListFilters filters, YearMonth referenceMonth, long page, long pageSize) {
        if (!filters.isActive())
            return listBySalesScenario(keyword, status, warehouseId, tradeType, salesChannel, page, pageSize);
        requireRead();
        String trade = upper(tradeType), channel = upper(salesChannel);
        validateSalesScenario(warehouseId, trade, channel);
        PiListCriteria criteria = listCriteria(filters, referenceMonth);
        customerScope.lockForBusiness();
        Long agent = CurrentOperator.hasRole("WEB_AGENT") ? agentId() : null;
        long currentPage = Math.min(10_000_000, Math.max(1, page));
        long size = Math.min(100, Math.max(1, pageSize));
        String query = normalize(keyword), state = upper(status);
        boolean includeLegacy = "CZECH_PI".equals(channel);
        if (criteria.fulfillmentCompleted() != null || criteria.dailyMonthStart() != null) {
            var candidates = mapper.selectFilteredCompletionCandidates(query, state, agent, warehouseId, trade, channel,
                    includeLegacy, criteria);
            criteria = criteria.withCompletedPiIds(workflow.completedPiIds(candidates));
        }
        var records = mapper.selectFilteredPage(query, state, agent, warehouseId, trade, channel, includeLegacy,
                criteria, (currentPage - 1) * size, size);
        records.forEach(pi -> { enrichFulfillment(pi); redactFinance(pi); });
        long total = mapper.countFiltered(query, state, agent, warehouseId, trade, channel, includeLegacy, criteria);
        return new PageResponse<>(records, currentPage, size, total);
    }

    private PiListCriteria listCriteria(PiListFilters filters, YearMonth referenceMonth) {
        var statuses = parseStatuses(filters.statuses(), PI_STATUSES, "PI 状态筛选无效");
        var paymentStatuses = parseStatuses(filters.paymentStatuses(), PAYMENT_STATUSES, "收款状态筛选无效");
        if (!paymentStatuses.isEmpty() && !canReadFinance())
            fail("PERMISSION_DENIED", "当前账号无权按收款状态筛选");
        YearMonth month = parseCreatedMonth(filters.createdMonth(), referenceMonth);
        boolean daily = Boolean.TRUE.equals(filters.dailyFollowUp());
        return new PiListCriteria(monthStart(month), month == null ? null : monthStart(month.plusMonths(1)),
                statuses, paymentStatuses, daily ? monthStart(referenceMonth) : null,
                daily ? monthStart(referenceMonth.plusMonths(1)) : null, filters.fulfillmentCompleted(), filters.linkedOrderId());
    }

    private static List<String> parseStatuses(String value, Set<String> allowed, String error) {
        if (value == null || value.isBlank()) return List.of();
        var statuses = Arrays.stream(value.split(",", -1)).map(PiServiceImpl::upper).distinct().toList();
        if (statuses.stream().anyMatch(status -> status == null || !allowed.contains(status)))
            fail("INVALID_PARAMETER", error);
        return statuses;
    }

    private static YearMonth parseCreatedMonth(String value, YearMonth referenceMonth) {
        String normalized = upper(value);
        if (normalized == null) return null;
        if ("CURRENT".equals(normalized)) return referenceMonth;
        if ("PREVIOUS".equals(normalized)) return referenceMonth.minusMonths(1);
        try {
            YearMonth month = YearMonth.parse(normalized);
            if (month.getYear() >= 1000 && month.getYear() < 9999) return month;
        } catch (DateTimeParseException error) {
            throw new BusinessException("INVALID_PARAMETER", "创建月份须为有效年月（YYYY-MM）");
        }
        throw new BusinessException("INVALID_PARAMETER", "创建月份须为有效年月（YYYY-MM）");
    }

    private static LocalDateTime monthStart(YearMonth month) {
        return month == null ? null : month.atDay(1).atStartOfDay();
    }

    @Override
    public PiView get(long id) {
        requireRead();
        PiView pi = require(id);
        checkReadScope(pi);
        return enrich(pi);
    }

    @Override
    public PageResponse<PiView> listBySalesScenario(String keyword, String status, Long warehouseId,
            String tradeType, String salesChannel, long page, long pageSize) {
        requireRead();
        String trade = upper(tradeType), channel = upper(salesChannel);
        validateSalesScenario(warehouseId, trade, channel);
        if (trade == null && channel == null)
            return listByWarehouse(keyword, status, warehouseId, page, pageSize);
        customerScope.lockForBusiness();
        long currentPage = Math.min(10_000_000, Math.max(1, page));
        long size = Math.min(100, Math.max(1, pageSize));
        Long agent = CurrentOperator.hasRole("WEB_AGENT") ? agentId() : null;
        String query = normalize(keyword), state = upper(status);
        var records = mapper.selectPageBySalesScenario(query, state, agent, warehouseId, trade,
                channel, "CZECH_PI".equals(channel), (currentPage - 1) * size, size);
        records.forEach(pi -> { enrichFulfillment(pi); redactFinance(pi); });
        return new PageResponse<>(records, currentPage, size,
                mapper.countBySalesScenario(query, state, agent, warehouseId, trade, channel, "CZECH_PI".equals(channel)));
    }

    private static void validateSalesScenario(Long warehouseId, String trade, String channel) {
        if (channel != null && !Set.of("CHINA_SALES", "CZECH_PI").contains(channel))
            fail("INVALID_PARAMETER", "销售入口类型无效");
        if (trade != null && !Set.of("DOMESTIC", "EXPORT").contains(trade))
            fail("INVALID_PARAMETER", "贸易类型须为内销或外销");
        if (warehouseId != null && warehouseId <= 0) fail("INVALID_PARAMETER", "请选择有效的出库仓库");
    }

    @Override
    public Map<String, Object> getDispatchBatch(long piId, long batchId) {
        var pi = get(piId);
        var batch = dispatch.get(batchId);
        if (batch == null || !Objects.equals(pi.getSeriesId(), batch.seriesId()))
            fail("PI_BATCH_NOT_FOUND", "该PI没有此出库批次");
        var vehicles = dispatch.vehicles(batchId);
        if (!CurrentOperator.hasRole("WEB_AGENT") && purchaseContracts != null) {
            var contracts = purchaseContracts.findForStockRecords(vehicles.stream().map(row -> (String) row.get("stockOutNo")).toList());
            vehicles = vehicles.stream().map(row -> {
                Map<String, Object> result = new LinkedHashMap<>(row);
                var contract = contracts.get(row.get("stockOutNo"));
                if (contract != null) {
                    result.put("purchaseContractParty", contract.purchaseContractParty());
                    result.put("purchaseContractNo", contract.purchaseContractNo());
                }
                return result;
            }).toList();
        }
        return Map.of("batch", batch, "vehicles", vehicles);
    }

    @Override
    @Transactional
    public PiView create(PiCreateRequest request) {
        requireInternal("PI_WRITE");
        validate(request);
        if(!request.revisionSources().isEmpty())fail("PI_REVISION_SOURCE_INVALID","新建PI请使用锁定转PI入口");
        reservations.lockInventory();
        return persistDraft(null, request);
    }

    /** 页面新建入口：新单必须来自明确的销售入口，单据模板由入口决定；通用 PI 工作台只办理已有单据。 */
    @Override
    @Transactional
    public PiView createFromSalesEntry(PiCreateRequest request) {
        requireSalesEntry(request);
        return create(request);
    }

    static void requireSalesEntry(PiCreateRequest request) {
        var business=request==null||request.document()==null?null:request.document().business();
        if(business==null||business.salesChannel()==null)
            throw new BusinessException("PI_SALES_CHANNEL_REQUIRED","新建 PI 请从「销售订单 → 外销」或「欧洲销售与交付 → 正常 PI 销售」进入；内销请办理购销合同");
    }

    @Override
    @Transactional
    public PiView update(long id, PiCreateRequest request) {
        requireInternal("PI_WRITE");
        validate(request);
        PiView existing = lockOrderAndPi(id);
        if (!"DRAFT".equals(existing.getStatus())) fail("INVALID_STATUS_TRANSITION", "只有草稿 PI 可以编辑");
        boolean initialBinding = existing.getSourceOrderId() == null && request.sourceOrderId() != null
                && existing.getPreviousRevisionId() == null && orderIds(existing).isEmpty();
        if (!Objects.equals(existing.getSourceOrderId(), request.sourceOrderId()) && !initialBinding) {
            fail("PI_SOURCE_ORDER_IMMUTABLE", "草稿的来源订单不可改绑，请取消后重新核对业务");
        }
        if (existing.getPreviousRevisionId() == null) {
            if(!request.revisionSources().isEmpty())fail("PI_REVISION_SOURCE_INVALID","新增来源须通过已确认PI的修订处理");
            requireNoFinancialOrShipmentActivity(existing);
        }
        else requireRevisionIdentity(existing, request.customerId(), request.agentId(), currency(request.currencyCode()));
        checkLinkedDraft(existing, request);
        return persistDraft(existing, request);
    }

    @Override
    @Transactional
    public PiView cancel(long id, PiCancelRequest request) {
        requireInternal("PI_WRITE");
        validate(request);
        PiView existing = lockOrderAndPi(id);
        if (!Set.of("DRAFT", "CONFIRMED").contains(existing.getStatus())) {
            fail("INVALID_STATUS_TRANSITION", "只有未放行的草稿或已确认 PI 可以取消");
        }
        boolean revisionDraft = "DRAFT".equals(existing.getStatus()) && existing.getPreviousRevisionId() != null;
        if (!revisionDraft) {
            requireNoFinancialOrShipmentActivity(existing);
            for (long orderId : orderIds(existing)) reservations.release(orderId, "取消PI：" + request.reason().trim());
        }
        if (mapper.updateStatus(id, existing.getStatus(), "CANCELLED", CurrentOperator.id(), false) != 1) {
            fail("PI_CANCEL_FAILED", "PI 取消失败");
        }
        audit(id, "取消 PI", Map.of("status", existing.getStatus()),
                Map.of("status", "CANCELLED", "releaseStatus", "BLOCKED"), request.reason().trim());
        return enrich(require(id));
    }

    private PiView persistDraft(PiView existing, PiCreateRequest request) {
        customerScope.requireCustomer(request.customerId());
        if (mapper.countEnabledCustomer(request.customerId()) != 1) {
            fail("CUSTOMER_NOT_FOUND", "客户不存在或已停用");
        }
        if (request.agentId() != null && mapper.countEnabledAgent(request.agentId()) != 1) {
            fail("AGENT_NOT_FOUND", "客户不存在或已停用");
        }
        String trade = upper(request.tradeType());
        if (!Set.of("DOMESTIC", "EXPORT").contains(trade)) {
            fail("TRADE_TYPE_INVALID", "贸易类型必须为 DOMESTIC 或 EXPORT");
        }
        String currency = currency(request.currencyCode());
        if(request.document()!=null && request.document().issueDate()!=null && request.document().validUntil()!=null
                && request.document().validUntil().isBefore(request.document().issueDate()))
            fail("PI_DOCUMENT_DATES_INVALID","有效期不能早于开单日期");
        if(templates!=null && request.document()!=null && normalize(request.document().templateCode())!=null)
            templates.requirePublished(request.document(),trade);
        List<PiCalculatedItem> items = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        BigDecimal subtotal = ZERO, lineDiscount = ZERO, lineTax = ZERO;
        for (PiItemRequest item : request.items()) {
            if (!seen.add(item.skuId())) fail("DUPLICATE_SKU", "PI 明细不能重复 SKU");
            PiSkuSnapshot sku = mapper.selectEnabledSku(item.skuId());
            if (sku == null) fail("SKU_NOT_FOUND", "SKU 或所属车型不存在或已停用");
            BigDecimal price = money(item.unitPrice());
            BigDecimal discount = optionalMoney(item.discountAmount());
            BigDecimal tax = optionalMoney(item.taxAmount());
            BigDecimal raw = money(price.multiply(BigDecimal.valueOf(item.quantity())));
            if (discount.compareTo(raw) > 0) fail("AMOUNT_INVALID", "行折扣不能大于行金额");
            BigDecimal line = money(raw.subtract(discount).add(tax));
            var image=images==null?new PiImageService.Snapshot(null,null):images.snapshot(sku.id(),item.imageAttachmentId());
            items.add(new PiCalculatedItem(sku.id(), sku.productModelId(), sku.skuCode(),
                    sku.productName(), sku.specification(), sku.modelName(), item.quantity(),
                    price, discount, tax, line,item.unit().trim(),image.attachmentId(),image.sha256()));
            subtotal = money(subtotal.add(raw));
            lineDiscount = money(lineDiscount.add(discount));
            lineTax = money(lineTax.add(tax));
        }
        if(existing==null || existing.getPreviousRevisionId()==null)
            checkSourceOrder(request, items, existing != null && existing.getSourceOrderId() != null);
        BigDecimal discount = money(optionalMoney(request.discountAmount()).add(lineDiscount));
        BigDecimal tax = money(optionalMoney(request.taxAmount()).add(lineTax));
        BigDecimal freight = optionalMoney(request.freightAmount());
        if (discount.compareTo(subtotal) > 0) fail("AMOUNT_INVALID", "总折扣不能大于商品金额");
        BigDecimal total = money(subtotal.subtract(discount).add(tax).add(freight).add(optionalMoney(request.otherFeeAmount())));
        BigDecimal deposit = money(request.depositRequiredAmount());
        // 发货放行门槛仅保留为可选记录；空值按零兼容现有非空金额列。
        BigDecimal shipment = optionalMoney(request.shipmentRequiredAmount());
        if (deposit.compareTo(total) > 0) {
            fail("AMOUNT_INVALID", "保留库存所需收款金额不能大于应付总额");
        }
        PiDocumentSnapshot document=existing==null && customerSnapshots!=null ? customerSnapshots.capture(request.customerId(),request.document()) : request.document();
        if(business!=null) {
            business.validateTerms(document,trade);
            if(fulfillmentProfiles!=null) {
                var previousDocument=existing==null?null:business.document(existing.getId());
                Long previousProfile=previousDocument==null||previousDocument.business()==null?null:previousDocument.business().fulfillmentProfileId();
                fulfillmentProfiles.validateSelection(document,trade,existing==null||!Objects.equals(previousProfile,document.business().fulfillmentProfileId()));
            }
            if(existing!=null&&existing.getPreviousRevisionId()!=null) {
                var baseline=business.document(existing.getPreviousRevisionId());
                if(baseline!=null&&baseline.business()!=null&&!sameFulfillmentTerms(baseline.business(),document.business()))
                    fail("PI_WAREHOUSE_IMMUTABLE","已确认PI不能换仓、改变出货来源或收款主体，请分别建立PI");
            }
        }
        if(document!=null && !validator.validate(document).isEmpty())fail("PI_DOCUMENT_INVALID","客户单据资料格式不正确");
        long id;
        if (existing == null) {
            if (request.sourceOrderId() != null)
                request = request.withSourceRequirement(mapper.selectSubmittedCustomerRequirement(request.sourceOrderId()));
            String no = "PI" + UUID.randomUUID().toString().replace("-", "").toUpperCase(Locale.ROOT);
            if (mapper.insertPi(no, request, trade, currency, subtotal, discount, tax, freight,
                    total, deposit, shipment, serialize(document), request.agentId(),
                    CurrentOperator.id()) != 1) fail("PI_CREATE_FAILED", "PI 创建失败");
            id = mapper.selectInsertedId();
        } else {
            id = existing.getId();
            if (mapper.updatePi(id, request, trade, currency, subtotal, discount, tax, freight,
                    total, deposit, shipment, serialize(document), request.agentId()) != 1) {
                fail("PI_UPDATE_FAILED", "PI 草稿更新失败");
            }
            mapper.deleteItems(id);
        }
        if (mapper.insertItems(id, items) != items.size()) fail("PI_CREATE_FAILED", "PI 明细创建失败");
        if (existing == null && series != null) {
            if (series.insertSeries(id) != 1 || series.assignSeries(id) != 1) fail("PI_CREATE_FAILED", "PI系列创建失败");
            if (request.sourceOrderId() != null && series.link(id,request.sourceOrderId(),"LEGACY_SOURCE") != 1)
                fail("PI_CREATE_FAILED", "PI来源订单关联失败");
        }
        if (existing != null && existing.getSourceOrderId() == null && request.sourceOrderId() != null && series != null
                && series.link(id, request.sourceOrderId(), "LEGACY_SOURCE") != 1)
            fail("PI_UPDATE_FAILED", "PI来源订单关联失败");
        if(existing!=null && quantityRevisions!=null)quantityRevisions.saveSources(id,request.revisionSources());
        audit(id, existing == null ? "创建 PI 草稿" : "编辑 PI 草稿", existing,
                Map.of("status", "DRAFT", "totalAmount", total, "currency", currency,
                        "skuCount", items.size(), "depositRequiredAmount", deposit,
                        "shipmentRequiredAmount", shipment, "request", request), request.remark());
        return enrich(require(id));
    }

    @Override
    @Transactional
    public PiView confirm(long id) {
        requireInternal("PI_WRITE");
        PiView pi = lockOrderAndPi(id);
        if(!"DRAFT".equals(pi.getStatus()))fail("INVALID_STATUS_TRANSITION","只有草稿 PI 可以确认");
        requirePublishableDocument(pi);
        if(business!=null)business.validateTerms(business.document(id),pi.getTradeType());
        PiView previousRevision = pi.getPreviousRevisionId() == null ? null
                : requireRevisionIdentity(pi, pi.getCustomerId(), pi.getAgentId(), pi.getCurrencyCode());
        if(previousRevision!=null && quantityRevisions!=null) {
            var requested=new TreeMap<Long,Integer>();
            for(var item:mapper.selectItems(id))requested.put(item.getSkuId(),item.getQuantity());
            quantityRevisions.apply(id,requested);
        }
        if (orderBinding != null) orderBinding.requireConfirmableBinding(pi);
        if (series != null && previousRevision == null) {
            for (long orderId : orderIds(pi)) {
                var order = fulfillmentOrders.selectForUpdate(orderId);
                if (!Set.of("DRAFT","PENDING","CONFIRMED").contains(order.getStatus()))
                    fail("INVALID_STATUS_TRANSITION", "履约子单已关闭或已有出库，不能确认PI");
                orderInventoryGuard.requireConfirmable(orderId);
                if (!"CONFIRMED".equals(order.getStatus())) {
                    if(fulfillmentOrders.updateStatus(orderId,"CONFIRMED")!=1
                            ||fulfillmentOrders.insertOperationLog("ORDER_UPDATE",order.getOrderNo(),"随PI确认履约订单",
                            CurrentOperator.id(),CurrentOperator.username(),order.getStatus(),"CONFIRMED",CurrentOperator.clientIp(),"PI:"+id)!=1)
                        fail("PI_CONFIRM_FAILED","履约订单确认失败");
                }
            }
        }
        if (!"DRAFT".equals(pi.getStatus())
                || mapper.updateStatus(id, "DRAFT", "CONFIRMED", CurrentOperator.id(), false) != 1) {
            fail("INVALID_STATUS_TRANSITION", "只有草稿 PI 可以确认");
        }
        if (pi.getPreviousRevisionId() != null && pi.getSeriesId() != null) {
            if (series.publishRevision(pi.getSeriesId(), id, pi.getPreviousRevisionId(), pi.getRevision()) != 1)
                fail("PI_REVISION_CONFLICT", "PI当前版本已变化，请刷新后重试");
            if (mapper.updateStatus(previousRevision.getId(), previousRevision.getStatus(), "SUPERSEDED", CurrentOperator.id(), false) != 1)
                fail("PI_REVISION_CONFLICT", "旧PI版本已变化，请刷新后重试");
            BigDecimal seriesPaid = mapper.paymentTotal(id);
            if (mapper.updatePaymentStatus(id, paymentStatus(seriesPaid, pi)) != 1)
                fail("PI_CONFIRM_FAILED", "修订付款状态保存失败");
        }
        audit(id, "确认 PI", Map.of("status", "DRAFT"), Map.of("status", "CONFIRMED"), null);
        if(archives!=null)archives.enqueue(require(id),"CONFIRMATION");
        BigDecimal paid = mapper.paymentTotal(id);
        if (business != null) {
            if (previousRevision != null) business.validateReservedWarehouse(require(id));
            var profile = fulfillmentProfiles == null ? null : fulfillmentProfiles.resolveProfile(business.document(id));
            // 后付款修订需重新授权；确认只校验现有占用容量，不把待授权误判成库存不足。
            if (previousRevision != null && (profile == null || !profile.rules().credit())
                    && paid.signum() > 0 && paid.compareTo(pi.getDepositRequiredAmount()) >= 0
                    && !business.reserveAfterPayment(require(id), paid)) {
                fail("PI_WAREHOUSE_STOCK_SHORTAGE", "修订数量超过指定仓库可用库存，不能确认修订");
            }
        } else {
            reservations.retainAfterPayment(pi, paid);
        }
        return enrich(require(id));
    }

    @Override
    @Transactional
    public PiView recordPayment(long id, PiPaymentRequest request) {
        requireInternal("PI_PAYMENT_CONFIRM");
        validate(request);
        PiPaymentRequest normalized = new PiPaymentRequest(normalize(request.requestId()),
                money(request.amount()), currency(request.currencyCode()),
                normalize(request.voucherObjectKey()), request.receivedAt() == null ? null
                        : request.receivedAt().truncatedTo(ChronoUnit.MILLIS), normalize(request.remark()),request.paymentMethod(),normalize(request.paymentMethodNote()));
        if("OTHER".equals(normalized.paymentMethod()) && normalized.paymentMethodNote()==null)
            fail("PAYMENT_METHOD_INVALID","其他收款方式须填写说明");
        if(normalized.paymentMethod()==null && normalized.paymentMethodNote()!=null)
            fail("PAYMENT_METHOD_INVALID","请先选择收款方式");
        if (normalized.receivedAt() != null && normalized.receivedAt().isAfter(LocalDateTime.now())) {
            fail("PAYMENT_DATE_INVALID", "到账时间不能晚于当前时间");
        }
        PiView pi = lockOrderAndPi(id);
        if (!Objects.equals(normalized.currencyCode(), pi.getCurrencyCode())) {
            fail("CURRENCY_MISMATCH", "收款币种与 PI 不一致");
        }
        PiPaymentView previous = mapper.selectPaymentByRequest(id, normalized.requestId());
        if (previous != null) {
            if (!samePayment(previous, normalized)) fail("PAYMENT_REQUEST_CONFLICT", "同一收款请求标识不能用于不同收款内容");
            return enrich(pi);
        }
        if (!PUBLISHED.contains(pi.getStatus())) fail("INVALID_STATUS_TRANSITION", "只有已确认 PI 可以登记收款");
        // 整个 PI 已出库时，后续尾款只更新收款台账；仍有待履约订单时沿用原放行与占库规则。
        var orderStatuses = mapper.selectLinkedOrderStatuses(id);
        boolean fullyShipped = !orderStatuses.isEmpty() && orderStatuses.stream().allMatch("SHIPPED"::equals);
        if (!fullyShipped && business != null) business.requireDocuments(id);
        BigDecimal before = mapper.paymentTotal(id);
        BigDecimal after = money(before.add(normalized.amount()));
        if (mapper.insertPayment(id, normalized, CurrentOperator.id()) != 1) fail("PI_PAYMENT_FAILED", "收款登记失败");
        String paymentStatus = paymentStatus(after, pi);
        if (mapper.syncSeriesPaymentStatus(id, after) < 1) fail("PI_PAYMENT_FAILED", "收款状态更新失败");
        String reservationStatus = "FULFILLED";
        if (!fullyShipped) {
            reservationStatus = business == null ? reservations.retainAfterPayment(pi, after)
                    : after.compareTo(pi.getDepositRequiredAmount()) < 0 ? "AWAITING_PAYMENT"
                    : business.reserveAfterPayment(pi, after) ? "PAID_HELD" : "AWAITING_WAREHOUSE_STOCK";
        }
        audit(id, "登记 PI 收款", Map.of("paidAmount", before, "paymentStatus", pi.getPaymentStatus()),
                Map.of("paidAmount", after, "paymentStatus", paymentStatus, "requestId", normalized.requestId(),
                        "amount", normalized.amount(), "currency", normalized.currencyCode(),
                        "reservationStatus", Objects.toString(reservationStatus, "NONE")), normalized.remark());
        return enrich(require(id));
    }

    @Override
    @Transactional
    public PiView reversePayment(long id,long paymentId,PiPaymentReverseRequest request) {
        requireInternal("PI_PAYMENT_REVERSE");CurrentOperator.requirePermission("PI_READ");validate(request);
        var r=new PiPaymentReverseRequest(request.requestId().trim(),request.revision(),request.reason().trim());
        var pi=lockOrderAndPi(id);
        Long activeId=mapper.currentRevisionId(id);long currentId=activeId==null?id:activeId;
        var current=currentId==id?pi:locked(currentId);
        if(series!=null) {Long seriesId=series.seriesId(id);if(seriesId!=null){var locked=series.lockSeries(seriesId);if(locked.currentPiId()!=currentId)fail("PI_REVISION_CONFLICT","当前版本已变化，请刷新核对");}}
        Long origin=mapper.paymentOrigin(id,paymentId);
        if(origin==null)fail("PI_PAYMENT_NOT_FOUND","该PI系列没有此收款记录");
        // Receipt uploads lock the originating PI before its payment, including receipts on older revisions.
        if(origin!=id && mapper.lockPi(origin)==null)fail("PI_PAYMENT_NOT_FOUND","收款所属PI不存在");
        var payment=mapper.selectPaymentForUpdate(id,paymentId);
        if(payment==null)fail("PI_PAYMENT_NOT_FOUND","该PI系列没有此收款记录");
        if("REVERSED".equals(payment.status())) {
            if(Objects.equals(payment.reversalRequestId(),r.requestId()) && Objects.equals(payment.reversalReason(),r.reason()) && payment.revision()==r.revision()+1)return enrich(require(id));
            fail("PI_PAYMENT_REVERSE_CONFLICT","此收款已撤回，请刷新核对原记录");
        }
        if(payment.revision()!=r.revision())fail("PI_PAYMENT_REVERSE_CONFLICT","收款记录已变化，请刷新后重试");
        if(!PUBLISHED.contains(current.getStatus()))fail("INVALID_STATUS_TRANSITION","仅已发布系列可撤回错误收款登记");
        BigDecimal before=mapper.paymentTotal(id);
        if(mapper.reversePayment(paymentId,r,CurrentOperator.id())!=1)fail("PI_PAYMENT_REVERSE_CONFLICT","收款已变更，请刷新核对");
        BigDecimal after=mapper.paymentTotal(id);
        if(mapper.syncSeriesPaymentStatus(id,after)<1 || mapper.blockReleaseAfterCorrection(currentId)!=1)fail("PI_PAYMENT_REVERSE_FAILED","收款状态更正失败");
        audit(id,"撤回PI错误收款登记",Map.of("paidAmount",before,"paymentId",paymentId,"status",payment.status(),"currentPiId",currentId,"releaseStatus",Objects.toString(current.getReleaseStatus(),"BLOCKED")),
                Map.of("paidAmount",after,"paymentId",paymentId,"status","REVERSED","currentPiId",currentId,"releaseStatus","BLOCKED","requestId",r.requestId()),r.reason());
        return enrich(require(id));
    }

    @Override
    @Transactional
    public PiView release(long id, PiReleaseRequest request) {
        requireInternal("PI_RELEASE");
        validate(request);
        PiView pi = lockOrderAndPi(id);
        if (!"CONFIRMED".equals(pi.getStatus())) fail("INVALID_STATUS_TRANSITION", "只有已确认且未放行的 PI 可以放行");
        BigDecimal required = optionalMoney(pi.getShipmentRequiredAmount());
        BigDecimal paid = mapper.paymentTotal(id);
        if(business!=null) {
            business.requirePaymentAuthorization(id);
            business.requireContract(id);
            if(!business.reserveAfterPayment(pi,paid))fail("PI_WAREHOUSE_STOCK_SHORTAGE","指定仓库可用库存不足或履约SKU不完整，请核对后重试；到账记录已保留");
            business.requireShipment(id);
        }
        for (long orderId : orderIds(pi)) {
            var reservation = reservations.lockReservation(orderId);
            if (reservation != null && reservation.remainingQuantity()>0 && java.util.Set.of("EXPIRED_REQUIRES_REACQUIRE", "RELEASED")
                    .contains(reservation.reservationStatus())) fail("ORDER_RESERVATION_EXPIRED", "订单占用已失效，须重新核对库存并办理占用后放行");
        }
        if (mapper.updateStatus(id, "CONFIRMED", "RELEASED", CurrentOperator.id(), true) != 1) {
            fail("PI_RELEASE_FAILED", "PI 发货放行失败");
        }
        audit(id, "放行 PI 发货", Map.of("status", "CONFIRMED", "releaseStatus", "BLOCKED"),
                Map.of("status", "RELEASED", "releaseStatus", "RELEASED", "paidAmount", paid,
                        "shipmentRequiredAmount", required), request.reason().trim());
        return enrich(require(id));
    }

    @Override
    @Transactional
    public PiView addLogistics(long id, PiLogisticsRequest request) {
        if(logisticsService!=null) {logisticsService.save(id,null,request);return get(id);}
        requireInternal("PI_LOGISTICS_WRITE");
        validate(request);
        String state = upper(request.status());
        if (state == null) state = "PLANNED";
        if (!Set.of("PLANNED", "SHIPPED").contains(state)) fail("LOGISTICS_STATUS_INVALID", "物流状态必须为 PLANNED 或 SHIPPED");
        PiView pi = lockOrderAndPi(id);
        if (!PUBLISHED.contains(pi.getStatus())) fail("INVALID_STATUS_TRANSITION", "当前 PI 不可登记物流");
        if ("SHIPPED".equals(state) && (!"RELEASED".equals(pi.getReleaseStatus())
                || normalize(request.carrier()) == null || normalize(request.trackingNo()) == null)) {
            fail("LOGISTICS_NOT_READY", "登记已发货物流须先放行 PI，并填写承运商及运单号");
        }
        PiLogisticsRequest normalized = new PiLogisticsRequest(request.batchNo().trim(),
                normalize(request.carrier()), normalize(request.trackingNo()), state, normalize(request.remark()));
        try {
            if (mapper.insertLogistics(id, normalized, CurrentOperator.id()) != 1) fail("PI_LOGISTICS_FAILED", "物流登记失败");
        } catch (org.springframework.dao.DuplicateKeyException error) {
            fail("LOGISTICS_BATCH_EXISTS", "该 PI 已有相同物流批次，请使用原记录");
        }
        audit(id, "登记 PI 物流", null, Map.of("batchNo", normalized.batchNo(), "status", state,
                "carrier", Objects.toString(normalized.carrier(), ""),
                "trackingNo", Objects.toString(normalized.trackingNo(), "")), normalized.remark());
        return enrich(require(id));
    }

    @Override
    public byte[] excel(long id) {
        CurrentOperator.requirePermission("PI_EXPORT");
        var pi=get(id);
        if(templates!=null&&"DRAFT".equals(pi.getStatus()))templates.selectRenderer(pi);
        return archives==null||"DRAFT".equals(pi.getStatus())?documents.excel(pi):archives.download(id,"xlsx");
    }

    @Override
    public byte[] pdf(long id) {
        CurrentOperator.requirePermission("PI_EXPORT");
        var pi=get(id);
        if(templates!=null&&"DRAFT".equals(pi.getStatus()))templates.selectRenderer(pi);
        return archives==null||"DRAFT".equals(pi.getStatus())?documents.pdf(pi):archives.download(id,"pdf");
    }

    private void checkSourceOrder(PiCreateRequest request, List<PiCalculatedItem> items, boolean editing) {
        if (request.sourceOrderId() == null) return;
        if (mapper.lockOrder(request.sourceOrderId()) == null) fail("ORDER_NOT_FOUND", "来源订单不存在");
        if(europeSales!=null && europeSales.selectFactoryOrderForSalesOrder(request.sourceOrderId())!=null)
            fail("PI_FACTORY_ORDER_CONFLICT","来源订单已用于工厂直签业务，请从欧洲销售与交付继续办理");
        var selectedChannel = mapper.selectOrderSalesChannel(request.sourceOrderId());
        if (selectedChannel != null) {
            var terms = request.document() == null ? null : request.document().business();
            String tradeType = upper(request.tradeType());
            String piSalesType = com.bike.server.order.SalesType.ofPi(tradeType,
                    terms == null ? null : terms.salesChannel(), terms == null ? null : terms.domesticShipment());
            selectedChannel.requireMatchingPi(piSalesType, tradeType);
        }
        reservations.lockReservation(request.sourceOrderId());
        if (!editing && (mapper.countForOrder(request.sourceOrderId()) > 0
                || series != null && series.currentPiForOrder(request.sourceOrderId()) != null)) fail("ORDER_PI_EXISTS", "来源订单已关联 PI");
        if (mapper.countOrder(request.sourceOrderId(), request.customerId(), request.agentId()) != 1) {
            fail("ORDER_NOT_FOUND", "来源订单不存在、已关闭、已有发货，或与 PI 的订单客户或所属客户不一致");
        }
        Map<Long, Long> requested = new TreeMap<>();
        for (PiCalculatedItem item : items) requested.merge(item.productModelId(), (long) item.quantity(), Long::sum);
        Map<Long, Long> ordered = new TreeMap<>();
        var sourceLines = mapper.selectOrderLines(request.sourceOrderId());
        for (PiOrderLine line : sourceLines) {
            if (line.selectedSkuId() != null && (items.size() != 1 || !line.selectedSkuId().equals(items.getFirst().skuId())))
                fail("ORDER_SKU_MISMATCH", "PI 商品必须与客户订单已选 SKU 一致");
            if (line.shippedQuantity() > 0) fail("ORDER_ALREADY_SHIPPED", "来源订单已有发货，不能补建 PI 门槛");
            ordered.merge(line.productModelId(), (long) line.quantity(), Long::sum);
        }
        if (ordered.size() != 1) fail("SOURCE_ORDER_UNSUPPORTED", "当前来源订单履约仅支持单车型，请先完善订单明细后关联");
        if (!requested.equals(ordered)) fail("ORDER_ITEMS_MISMATCH", "PI 的 SKU 所属车型及合计数量须与来源订单一致");
        if(skuInventory!=null) {
            var reserved=skuInventory.reservationItems(request.sourceOrderId());
            if (reserved.isEmpty() && sourceLines.size() == 1 && sourceLines.getFirst().selectedSkuId() == null && items.size() == 1) {
                // 只为无库存占用的客户旧单补录明确选定的规格，随 PI 草稿事务一起提交。
                mapper.updateMissingCustomerOrderSku(request.sourceOrderId(), items.getFirst().skuId());
            }
            if(!reserved.isEmpty()) {
                Map<Long,Long> fixedSkus=new TreeMap<>(),requestedSkus=new TreeMap<>();
                for(var item:reserved)fixedSkus.merge(item.skuId(),(long)item.orderedQty()-item.closedQty(),Long::sum);
                for(var item:items)requestedSkus.merge(item.skuId(),(long)item.quantity(),Long::sum);
                if(!fixedSkus.equals(requestedSkus))fail("ORDER_SKU_MISMATCH","PI的SKU及数量必须与来源订单固定SKU完全一致");
            }
        }
    }

    private boolean sameFulfillmentTerms(PiBusinessTerms baseline, PiBusinessTerms requested) {
        // 业务来源标记允许旧草稿补录，不改变已确认的仓库、出货地点或收款主体。
        return requested != null && Objects.equals(baseline.warehouseId(), requested.warehouseId())
                && Objects.equals(baseline.domesticShipment(), requested.domesticShipment())
                && Objects.equals(baseline.collectionEntity(), requested.collectionEntity())
                && Objects.equals(baseline.fulfillmentProfileId(), requested.fulfillmentProfileId())
                && Objects.equals(baseline.paymentDueDate(), requested.paymentDueDate())
                && Objects.equals(baseline.workflowMode(), requested.workflowMode())
                && Objects.equals(baseline.salesChannel(), requested.salesChannel());
    }

    private PiView enrich(PiView pi) {
        enrichFulfillment(pi);
        if(quantityRevisions!=null && !CurrentOperator.hasRole("WEB_AGENT"))pi.setRevisionSources(quantityRevisions.sources(pi.getId()));
        if(dispatch!=null)pi.setDispatchBatches(dispatch.batches(pi.getId()));
        pi.setItems(mapper.selectItems(pi.getId()));
        pi.setLogistics(logisticsMapper==null?mapper.selectLogistics(pi.getId()):logisticsMapper.list(pi.getId()));
        if (canReadFinance()) pi.setPayments(mapper.selectPayments(pi.getId()));
        if (pi.getDocumentJson() != null) {
            try { pi.setDocument(json.readValue(pi.getDocumentJson(), PiDocumentSnapshot.class)); }
            catch (JsonProcessingException error) { throw new BusinessException("PI_DOCUMENT_INVALID", "PI 单据快照无法读取"); }
        }
        redactFinance(pi);
        return pi;
    }

    private static boolean canReadFinance() {
        return com.bike.server.common.FinancialAuditAccess.allowed();
    }

    private void redactFinance(PiView pi) {
        if (!canReadFinance()) {
            pi.setPayments(List.of());
            pi.setPaidAmount(null);
            pi.setPaymentStatus(null);
        }
        if (CurrentOperator.hasRole("WEB_AGENT")) {
            pi.setDepositRequiredAmount(null);
            pi.setShipmentRequiredAmount(null);
            pi.setReleaseStatus(null);
            pi.setReleasedAt(null);
            if (Set.of("PAID_HELD", "CREDIT_HELD", "TIMED_ACTIVE").contains(Objects.toString(pi.getReservationStatus(), ""))) {
                pi.setReservationStatus("ACTIVE");
            }
        }
    }

    private void requirePublishableDocument(PiView pi) {
        if (!"DRAFT".equals(pi.getStatus())) fail("INVALID_STATUS_TRANSITION", "只有草稿 PI 可以确认");
        PiDocumentSnapshot snapshot;
        try {
            snapshot = pi.getDocumentJson() == null ? null
                    : json.readValue(pi.getDocumentJson(), PiDocumentSnapshot.class);
        } catch (JsonProcessingException error) {
            throw new BusinessException("PI_DOCUMENT_INVALID", "PI 单据快照无法读取");
        }
        if (snapshot == null || normalize(snapshot.sellerName()) == null
                || normalize(snapshot.paymentTerms()) == null || normalize(snapshot.deliveryTerms()) == null
                || normalize(snapshot.templateCode()) == null || normalize(snapshot.templateVersion()) == null) {
            fail("PI_DOCUMENT_INCOMPLETE", "确认 PI 前须填写卖方、付款与交付条款以及模板编号和版本");
        }
        if(templates!=null) {
            templates.requirePublished(snapshot,pi.getTradeType());
            if(snapshot.issueDate()==null||snapshot.validUntil()==null||snapshot.validUntil().isBefore(snapshot.issueDate()))
                fail("PI_DOCUMENT_DATES_INVALID","确认前须填写开单日期及不早于开单日期的有效期");
            if(normalize(snapshot.buyerAddress())==null||normalize(snapshot.buyerContact())==null
                    ||normalize(snapshot.shippingAddress())==null||normalize(snapshot.transportMode())==null)
                fail("PI_DOCUMENT_INCOMPLETE","确认前须填写买方地址、联系方式、收货地址及运输方式");
            if("EXPORT".equals(pi.getTradeType())
                    &&(normalize(snapshot.buyerCountry())==null||normalize(snapshot.sellerCountry())==null))
                fail("PI_DOCUMENT_INCOMPLETE","外销PI须填写买卖方国家/地区");
        }
    }

    private PiView require(long id) {
        PiView pi = mapper.selectById(id);
        if (pi == null) fail("PI_NOT_FOUND", "PI 不存在");
        customerScope.requireCustomer(pi.getCustomerId());
        return pi;
    }

    private PiView locked(long id) {
        if (mapper.lockPi(id) == null) fail("PI_NOT_FOUND", "PI 不存在");
        PiView pi = mapper.selectForUpdate(id);
        if (pi == null) fail("PI_NOT_FOUND", "PI 不存在");
        customerScope.requireCustomer(pi.getCustomerId());
        return pi;
    }

    private PiView lockOrderAndPi(long id) {
        reservations.lockInventory();
        PiView observed = require(id);
        for (long orderId : orderIds(observed)) {
            if(mapper.lockOrder(orderId)==null) fail("ORDER_NOT_FOUND", "来源订单不存在");
            reservations.lockReservation(orderId);
        }
        return locked(id);
    }

    private void requireNoFinancialOrShipmentActivity(PiView pi) {
        if (mapper.countPayments(pi.getId()) > 0) fail("PI_HAS_PAYMENTS", "PI 已有收款记录，不能编辑或直接取消");
        for (long orderId : orderIds(pi)) {
            if(mapper.countShipments(orderId)>0) fail("PI_HAS_SHIPMENTS", "PI 来源订单已有实际出库记录，不能编辑或直接取消");
        }
    }

    /** A commercial draft does not change the party or currency of existing receipts and fulfillment. */
    private PiView requireRevisionIdentity(PiView pi, Long customerId, Long agentId, String currencyCode) {
        PiView previous = locked(pi.getPreviousRevisionId());
        var current = series.lockSeries(pi.getSeriesId());
        if (current == null || current.currentPiId() != previous.getId() || !PUBLISHED.contains(previous.getStatus()))
            fail("PI_REVISION_CONFLICT", "修订基线已变化，请基于当前有效版本重新修订");
        if (!Objects.equals(previous.getCustomerId(), customerId) || !Objects.equals(previous.getAgentId(), agentId))
            fail("PI_REVISION_PARTY_IMMUTABLE", "修订须保留原订单客户和所属客户，不能转移既有收款或履约");
        if (!Objects.equals(previous.getCurrencyCode(), currencyCode))
            fail("PI_REVISION_CURRENCY_IMMUTABLE", "同一PI系列须保持币种一致，不能转换既有到账金额");
        return previous;
    }

    private List<Long> orderIds(PiView pi) {
        if(series!=null) return series.orderIds(pi.getId());
        return pi.getSourceOrderId()==null ? List.of() : List.of(pi.getSourceOrderId());
    }

    private void enrichFulfillment(PiView pi) {
        if(series==null) return;
        pi.setSeriesId(series.seriesId(pi.getId()));
        var lines=series.fulfillment(pi.getId());
        if(CurrentOperator.hasRole("WEB_AGENT")) lines=lines.stream().map(line -> new PiFulfillmentLine(
                line.orderId(),line.orderNo(),line.status(),line.skuId(),line.skuCode(),line.orderedQty(),
                line.shippedQty(),line.closedQty(),line.remainingQty(),Set.of("PAID_HELD","CREDIT_HELD","TIMED_ACTIVE").contains(line.reservationStatus())?"ACTIVE":line.reservationStatus())).toList();
        pi.setFulfillment(lines);
        if(!lines.isEmpty()) {
            var states=lines.stream().map(PiFulfillmentLine::reservationStatus).distinct().toList();
            pi.setReservationStatus(states.size()==1?states.getFirst():"MIXED");
        }
    }

    private void checkLinkedDraft(PiView pi,PiCreateRequest request) {
        if(series==null) return;
        var lines=series.fulfillment(pi.getId());
        if(lines.isEmpty()) return;
        if(!Objects.equals(pi.getCustomerId(),request.customerId())||!Objects.equals(pi.getAgentId(),request.agentId()))
            fail("LOCK_CUSTOMER_MISMATCH","锁定转换的PI必须保留原订单客户和所属客户");
        if(pi.getPreviousRevisionId()!=null && quantityRevisions!=null) {
            var requested=new TreeMap<Long,Integer>();
            for(var item:request.items()) {
                if(requested.put(item.skuId(),item.quantity())!=null)fail("DUPLICATE_SKU","PI明细不能重复SKU");
            }
            quantityRevisions.validate(pi.getId(),requested,request.revisionSources());return;
        }
        if(pi.getSourceOrderId()!=null)return;
        var fixed=new TreeMap<Long,Long>();
        for(var line:lines) {
            if(line.skuId()==null) fail("ORDER_SKU_MISMATCH","履约子单缺少SKU，请先核对");
            fixed.merge(line.skuId(),(long)line.orderedQty()-line.closedQty(),Long::sum);
        }
        var actual=new TreeMap<Long,Long>();
        for(var item:request.items())actual.merge(item.skuId(),(long)item.quantity(),Long::sum);
        if(!fixed.equals(actual))fail("ORDER_SKU_MISMATCH","草稿SKU及数量必须与所有履约子单一致");
    }

    private static void requireRead() {
        CurrentOperator.requireWebAccess();
        CurrentOperator.requirePermission("PI_READ");
    }

    private static void requireInternal(String permission) {
        CurrentOperator.requireInternalWebAccess();
        CurrentOperator.requirePermission(permission);
    }

    private static void checkReadScope(PiView pi) {
        if (CurrentOperator.hasRole("WEB_AGENT") && (!Objects.equals(agentId(), pi.getAgentId())
                || !PUBLISHED.contains(pi.getStatus()))) fail("FORBIDDEN", "无权访问该 PI 或 PI 尚未发布");
    }

    private static Long agentId() {
        Long id = CurrentOperator.agentId();
        if (id == null) fail("AGENT_NOT_BOUND", "当前账号未绑定所属客户");
        return id;
    }

    private <T> void validate(T request) {
        if (request == null) fail("INVALID_PARAMETER", "请求内容不能为空");
        var errors = validator.validate(request);
        if (!errors.isEmpty()) fail("INVALID_PARAMETER", errors.stream()
                .map(jakarta.validation.ConstraintViolation::getMessage).sorted().findFirst().orElse("参数不正确"));
    }

    private String serialize(Object value) {
        if (value == null) return null;
        try { return json.writeValueAsString(value); }
        catch (JsonProcessingException error) { throw new BusinessException("PI_DOCUMENT_INVALID", "PI 单据快照无法保存"); }
    }

    private void audit(long id, String action, Object before, Object after, String remark) {
        String summary = normalize(remark);
        if (summary != null && summary.length() > 500) summary = summary.substring(0, 500);
        if (logs.insert("PI", Long.toString(id), action, CurrentOperator.id(), CurrentOperator.username(),
                serialize(before), serialize(after), CurrentOperator.clientIp(), summary) != 1) {
            fail("PI_AUDIT_FAILED", "PI 操作记录保存失败");
        }
    }

    private static boolean samePayment(PiPaymentView previous, PiPaymentRequest request) {
        return previous.amount().compareTo(request.amount()) == 0
                && Objects.equals(previous.currencyCode(), request.currencyCode())
                && Objects.equals(previous.voucherObjectKey(), request.voucherObjectKey())
                && Objects.equals(previous.remark(), request.remark())
                && Objects.equals(previous.paymentMethod(),request.paymentMethod())
                && Objects.equals(previous.paymentMethodNote(),request.paymentMethodNote())
                && (request.receivedAt() == null || Objects.equals(previous.receivedAt(), request.receivedAt()));
    }

    private static String paymentStatus(BigDecimal paid, PiView pi) {
        if (paid.compareTo(pi.getTotalAmount()) >= 0) return "PAID";
        if (paid.compareTo(pi.getDepositRequiredAmount()) >= 0) return "DEPOSIT_MET";
        return paid.signum() > 0 ? "PARTIAL" : "UNPAID";
    }

    private static String currency(String value) {
        String normalized = upper(value);
        try { Currency.getInstance(normalized); }
        catch (IllegalArgumentException | NullPointerException error) { throw new BusinessException("CURRENCY_INVALID", "请使用有效的三位 ISO 币种代码"); }
        return normalized;
    }

    private static BigDecimal optionalMoney(BigDecimal value) { return value == null ? ZERO : money(value); }

    private static BigDecimal money(BigDecimal value) {
        if (value == null || value.signum() < 0 || value.compareTo(MAX_MONEY) > 0) {
            fail("AMOUNT_INVALID", "金额须为非负数且不能超出16位整数和2位小数的范围");
        }
        try { return value.setScale(2, RoundingMode.UNNECESSARY); }
        catch (ArithmeticException error) { throw new BusinessException("AMOUNT_INVALID", "金额最多保留两位小数，请先确认金额计算口径"); }
    }

    private static String normalize(String value) { return value == null || value.isBlank() ? null : value.trim(); }
    private static String upper(String value) { String text = normalize(value); return text == null ? null : text.toUpperCase(Locale.ROOT); }
    private static void fail(String code, String message) { throw new BusinessException(code, message); }
}
