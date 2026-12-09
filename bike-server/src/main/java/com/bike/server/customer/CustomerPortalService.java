package com.bike.server.customer;

import com.bike.server.common.PageResponse;
import jakarta.validation.constraints.*;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

public interface CustomerPortalService {
    Company getCompany();
    List<Model> listModels();
    List<OrderSku> listOrderSkus(long modelId);
    record OrderSku(long id, String skuCode, String productName, String specification) {}
    PageResponse<Order> listOrders(long page);
    Order submitOrder(OrderRequest request);
    Account createAccount(AccountRequest request);
    List<Order> listUnreadOrders();
    void acknowledgeOrder(long orderId);
    List<InventoryLockNotice> listUnreadInventoryLocks();
    void acknowledgeInventoryLock(long lockId);

    record Company(long id, String name) {}
    record Model(long id, String name, long availableQty) {}
    record Order(long id, String orderNo, long customerId, String customerName, long modelId,
                 String modelName, int orderQty, int shippedQty, String status,
                 LocalDate plannedShipDate, String remark, LocalDateTime createdAt) {}
    record InventoryLockNotice(long id, String lockNo, String customerName, String modelName,
                               int remainingQty, LocalDateTime expireTime, LocalDateTime createdAt, String batchNo,
                               List<InventoryLockLine> lines) {}
    record InventoryLockLine(long id, String lockNo, String modelName, String skuCode, int remainingQty) {}
    record OrderRequest(@NotBlank @Pattern(regexp="[a-zA-Z0-9-]{16,64}") String requestId,
                        @Positive long modelId, @Min(1) @Max(100000) int quantity,
                        @FutureOrPresent LocalDate plannedShipDate, @Size(max=500) String remark, @Positive Long skuId) {}
    record AccountRequest(@NotBlank(message="请填写登录账号") @Size(max=64, message="登录账号最多64个字符") String username,
                          @NotBlank @Size(min=8,max=72) String password,
                          @NotBlank @Size(max=100) String displayName, @Positive Long customerId,
                          @Size(max=150) String companyName) {}
    record Account(long userId, String username, long customerId, String companyName) {}
    record Submission(long orderId, long customerId, long modelId, int quantity, LocalDate plannedShipDate, String remark, Long skuId) {}
}

