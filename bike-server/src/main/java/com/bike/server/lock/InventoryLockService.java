package com.bike.server.lock;

import com.bike.server.common.PageResponse;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.time.Instant;

public interface InventoryLockService {
    InventoryLockView getByNo(String lockNo);
    PageResponse<InventoryLockView> list(Long agentId,long page,long pageSize);
    InventoryLockView create(InventoryLockCreateRequest request);
    CustomerLockReceipt lockCustomerInventory(CustomerLockRequest request);
    CustomerLockBatchReceipt lockCustomerInventoryBatch(CustomerLockBatchRequest request);
    InventoryLockView release(long id,String reason);
    InventoryLockView convert(long id,int quantity);
    PageResponse<LegacyConversionAuditView> legacyConversions(long page,long pageSize);

    java.util.List<LockSkuOption> listLockableSkus(long modelId);
    record LockSkuOption(long skuId, String skuCode, String productName, String specification, long availableQty) {}

    record CustomerLockRequest(@NotBlank @Size(max = 64) String requestId, @Positive long modelId,
                               @Positive int quantity, @Size(max = 500) String customerRequirement, Long skuId) {
        public CustomerLockRequest {
            customerRequirement = customerRequirement == null || customerRequirement.isBlank() ? null : customerRequirement.strip();
        }
        public CustomerLockRequest(String requestId, long modelId, int quantity, String customerRequirement) {
            this(requestId, modelId, quantity, customerRequirement, null);
        }
        public CustomerLockRequest(String requestId, long modelId, int quantity) {
            this(requestId, modelId, quantity, null, null);
        }
    }
    record CustomerLockReceipt(String lockNo, Instant expireTime) {}
    record CustomerLockBatchReceipt(String batchNo, List<CustomerLockReceipt> locks) {}
    record CustomerLockItem(@Positive long modelId, @Positive long skuId, @Positive int quantity) {}
    record CustomerLockBatchRequest(@NotBlank @Size(max = 64) String requestId,
                                    @NotEmpty @Size(max = 100) List<@NotNull @Valid CustomerLockItem> items,
                                    @Size(max = 500) String customerRequirement) {}
}
