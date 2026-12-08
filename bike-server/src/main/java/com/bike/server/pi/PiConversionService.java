package com.bike.server.pi;

import com.bike.server.common.*;
import com.bike.server.lock.*;
import com.bike.server.order.DomesticSkuOrderRequest;
import com.bike.server.order.DomesticSkuOrderService;
import com.bike.server.production.ProductionGuard;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Validator;
import java.security.MessageDigest;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PiConversionService {
    @org.springframework.beans.factory.annotation.Autowired private com.bike.server.common.CustomerScopeAccess customerScope;
    @org.springframework.beans.factory.annotation.Autowired private PiOrderBindingService orderBinding;
    private final InventoryLockMapper locks;
    private final DomesticSkuOrderService skuOrders;
    private final PiService pis;
    private final PiSeriesMapper series;
    private final ProductionGuard guard;
    private final ObjectMapper json;
    private final Validator validator;
    public PiConversionService(InventoryLockMapper locks, DomesticSkuOrderService skuOrders, PiService pis,
            PiSeriesMapper series, ProductionGuard guard, ObjectMapper json, Validator validator) {
        this.locks=locks; this.skuOrders=skuOrders; this.pis=pis; this.series=series;
        this.guard=guard; this.json=json; this.validator=validator;
    }
    @Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public PageResponse<Map<String,Object>> options(long customerId,Long agentId,String keyword,long page) {
        return options(customerId,agentId,false,keyword,page);
    }
    /** anyAgent=true 时不按代理商过滤（新建时尚未选代理商），结果带出各锁定的代理商供前端自动带入。 */
    @Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public PageResponse<Map<String,Object>> options(long customerId,Long agentId,boolean anyAgent,String keyword,long page) {
        CurrentOperator.requireInternalWebAccess();
        for(String permission:List.of("PI_READ","PI_WRITE","AGENT_LOCK_WRITE"))CurrentOperator.requirePermission(permission);
        customerScope.requireCustomer(customerId);
        long p=Math.min(10000000,Math.max(1,page));
        String query=keyword==null||keyword.isBlank()?null:keyword.trim();
        boolean all=anyAgent&&agentId==null;
        return new PageResponse<>(series.lockOptions(customerId,agentId,all,query,(p-1)*20),p,20,series.countLockOptions(customerId,agentId,all,query));
    }
    @Transactional(readOnly=true)
    public List<Map<String,Object>> listModelLockSkuOptions(long lockId) {
        CurrentOperator.requireInternalWebAccess();
        for (String permission : List.of("PI_READ","PI_WRITE","AGENT_LOCK_WRITE")) CurrentOperator.requirePermission(permission);
        var lock = locks.selectById(lockId);
        if (lock == null) fail("INVENTORY_LOCK_NOT_FOUND","来源锁定不存在");
        customerScope.requireCustomer(lock.getCustomerId());
        if (!"MODEL_LEGACY".equals(lock.getScopeType())) fail("INVALID_PARAMETER","请选择车型锁定");
        if (!lock.getExpireTime().isAfter(locks.selectDatabaseTime())) fail("INVENTORY_LOCK_EXPIRED","原锁定已到期");
        if (!List.of("LOCKED","PARTIAL_CONVERTED").contains(lock.getStatus())) fail("INVENTORY_LOCK_CONFLICT","原锁定已关闭");
        return series.selectModelLockSkuOptions(lockId);
    }
    /** 可转锁定为空时给前端提示原因：到期、已转完 / 已释放、属于其他代理商的数量。权限与锁定查询一致。 */
    @Transactional(readOnly=true)
    public Map<String,Object> optionSummary(long customerId,Long agentId,boolean anyAgent) {
        CurrentOperator.requireInternalWebAccess();
        for(String permission:List.of("PI_READ","PI_WRITE","AGENT_LOCK_WRITE"))CurrentOperator.requirePermission(permission);
        customerScope.requireCustomer(customerId);
        return series.lockOptionSummary(customerId,agentId,anyAgent&&agentId==null);
    }
    /** 页面“从 SKU 锁定生成 PI”：与新建 PI 相同，须来自外销或欧洲销售入口。 */
    @Transactional
    public PiView convertFromSalesEntry(PiConversionRequest input) {
        if(input!=null) PiServiceImpl.requireSalesEntry(input.pi());
        return convert(input);
    }
    @Transactional
    public PiView convert(PiConversionRequest input) {
        CurrentOperator.requireInternalWebAccess();
        for(String permission:List.of("PI_READ","PI_WRITE","ORDER_WRITE","AGENT_LOCK_WRITE")) CurrentOperator.requirePermission(permission);
        if(input==null||!validator.validate(input).isEmpty()) fail("INVALID_PARAMETER","PI转换参数不合法");
        if(input.pi().sourceOrderId()!=null) fail("INVALID_PARAMETER","锁定转换由系统生成履约订单，请勿另填来源订单");
        var sources=input.sources().stream().sorted(Comparator.comparingLong(PiConversionRequest.Source::lockId)).toList();
        if(sources.stream().map(PiConversionRequest.Source::lockId).distinct().count()!=sources.size()) fail("INVALID_PARAMETER","同一锁定不能重复提交");
        var request=new PiConversionRequest(input.requestId().trim(),sources,input.pi());
        customerScope.requireCustomer(request.pi().customerId());
        guard.lock();
        String hash=hash(request);
        var prior=series.conversion(CurrentOperator.id(),request.requestId());
        if(prior!=null) {
            if(!prior.payloadHash().equals(hash)) fail("PI_CONVERSION_CONFLICT","同一转换标识不能用于不同内容");
            return pis.get(prior.piId());
        }
        var customerRequirements = new LinkedHashSet<String>();
        InventoryLockView modelLock = null;
        var expected=new TreeMap<Long,Long>();
        for(var source:sources) {
            var lock=locks.selectById(source.lockId());
            if(lock==null) fail("INVENTORY_LOCK_NOT_FOUND","来源锁定不存在");
            if ("MODEL_LEGACY".equals(lock.getScopeType())) {
                customerScope.requireCustomer(lock.getCustomerId());
                if (sources.size()!=1 || request.pi().items().size()!=1) fail("PI_MODEL_LOCK_SKU_REQUIRED","每次请选择一条车型锁定及一个具体规格");
                if (lock.getCustomerId()!=null && !Objects.equals(lock.getCustomerId(),request.pi().customerId())
                        || !Objects.equals(lock.getAgentId(),request.pi().agentId())) fail("LOCK_CUSTOMER_MISMATCH","订单客户或所属客户与原锁定不符");
                modelLock = lock;
                expected.put(request.pi().items().getFirst().skuId(), (long)source.quantity());
                continue;
            }
            if(lock.getSkuId()==null||(!lock.isCustomerSkuLock() && !"SKU".equals(lock.getScopeType()))) fail("PI_SKU_LOCK_REQUIRED","请选择有效的来源锁定");
            customerScope.requireCustomer(lock.getCustomerId());
            boolean assignCustomer = lock.isCustomerSkuLock() && lock.getCustomerId()==null && (sources.size()==1 || lock.getWholeBatchId() != null);
            if((!assignCustomer && !Objects.equals(lock.getCustomerId(),request.pi().customerId()))||!Objects.equals(lock.getAgentId(),request.pi().agentId()))
                fail("LOCK_CUSTOMER_MISMATCH","所有锁定必须属于PI所选的同一订单客户与所属客户");
            if (lock.getCustomerRequirement() != null) customerRequirements.add(lock.getCustomerRequirement());
            expected.merge(lock.getSkuId(),(long)source.quantity(),Long::sum);
        }
        var actual=new TreeMap<Long,Long>();
        for(var item:request.pi().items()) actual.merge(item.skuId(),(long)item.quantity(),Long::sum);
        if(!expected.equals(actual)) fail("ORDER_SKU_MISMATCH","PI各SKU数量必须等于本次来源锁定转换量");
        var business=request.pi().document()==null?null:request.pi().document().business();
        // 幂等重试先返回原草稿；首次转换在消耗锁定和生成订单前核对实际出库仓。
        if (business != null && business.warehouseId() != null) {
            orderBinding.requireStockForWarehouse(business.warehouseId(), expected, 0L);
        }
        String salesType=com.bike.server.order.SalesType.ofPi(request.pi().tradeType(),business==null?null:business.salesChannel(),business==null?null:business.domesticShipment());
        var orderSources = sources.stream().map(source -> new DomesticSkuOrderRequest.Source(source.lockId(), source.quantity())).toList();
        var orderRequest = new DomesticSkuOrderRequest("PI_" + UUID.randomUUID(), request.pi().customerId(),
                request.pi().agentId(), request.pi().plannedShipDate(), "PI 锁定转单", null, null, List.of(), orderSources);
        var order = modelLock == null ? skuOrders.createForPi(orderRequest, salesType)
                : skuOrders.createForModelLockPi(orderRequest, salesType, modelLock, expected.firstKey());
        // PI 校验、来源扣减、履约订单和关联在同一事务内完成。
        var piRequest = request.pi();
        if (modelLock != null && modelLock.getLockRequestId() != null)
            piRequest = piRequest.withSourceRequirement(modelLock.getRemark());
        if (!customerRequirements.isEmpty()) piRequest = piRequest.withSourceRequirement(String.join("\n", customerRequirements));
        PiView pi=pis.create(piRequest);
        if(series.link(pi.getId(),order.getId(),"SKU_CONVERSION")!=1) fail("PI_CONVERSION_FAILED","履约订单关联失败");
        if(series.saveConversion(CurrentOperator.id(),request.requestId(),hash,pi.getId())!=1) fail("PI_CONVERSION_FAILED","转换幂等记录保存失败");
        return pis.get(pi.getId());
    }
    private String hash(PiConversionRequest request) {
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(request)));}
        catch(Exception error){throw new IllegalStateException("Cannot hash PI conversion",error);}
    }
    private static void fail(String code,String message){throw new BusinessException(code,message);}
}
