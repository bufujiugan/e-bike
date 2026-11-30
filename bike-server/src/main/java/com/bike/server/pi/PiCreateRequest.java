package com.bike.server.pi;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import com.bike.server.pi.PiConversionRequest.Source;

public record PiCreateRequest(
        @NotNull(message = "客户不能为空") @Positive Long customerId,
        @Positive Long agentId,
        @Positive Long sourceOrderId,
        @NotBlank(message = "贸易类型不能为空") @Size(max = 32) String tradeType,
        @NotBlank(message = "币种不能为空") @Size(max = 3) String currencyCode,
        LocalDate plannedShipDate,
        @DecimalMin("0.00") @Digits(integer = 16, fraction = 2) BigDecimal discountAmount,
        @DecimalMin("0.00") @Digits(integer = 16, fraction = 2) BigDecimal taxAmount,
        @DecimalMin("0.00") @Digits(integer = 16, fraction = 2) BigDecimal freightAmount,
        @NotNull(message = "请明确填写保留库存所需收款金额")
        @DecimalMin("0.00") @Digits(integer = 16, fraction = 2) BigDecimal depositRequiredAmount,
        @DecimalMin("0.00") @Digits(integer = 16, fraction = 2) BigDecimal shipmentRequiredAmount,
        @Size(max = 1000, message = "备注长度不能超过1000") String remark,
        @Valid PiDocumentSnapshot document,
        @NotEmpty(message = "至少需要一条 PI 明细") @Size(max = 100)
        @Valid List<@NotNull PiItemRequest> items,
        @DecimalMin("0.00") @Digits(integer=16,fraction=2) BigDecimal otherFeeAmount,
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
        @Size(max=100) @Valid List<@NotNull Source> revisionSources) {
    /** 来源有客户原话且经办人尚未填写 PI 备注时，保存原单需求。 */
    public PiCreateRequest withSourceRequirement(String requirement) {
        if (remark != null && !remark.isBlank() || requirement == null || requirement.isBlank()) return this;
        return new PiCreateRequest(customerId,agentId,sourceOrderId,tradeType,currencyCode,plannedShipDate,
                discountAmount,taxAmount,freightAmount,depositRequiredAmount,shipmentRequiredAmount,requirement,
                document,items,otherFeeAmount,revisionSources);
    }
    public PiCreateRequest {
        revisionSources = revisionSources == null ? List.of() : java.util.Collections.unmodifiableList(new java.util.ArrayList<>(revisionSources));
    }
    public PiCreateRequest(Long customerId,Long agentId,Long sourceOrderId,String tradeType,String currencyCode,LocalDate plannedShipDate,
            BigDecimal discountAmount,BigDecimal taxAmount,BigDecimal freightAmount,BigDecimal depositRequiredAmount,
            BigDecimal shipmentRequiredAmount,String remark,PiDocumentSnapshot document,List<PiItemRequest> items,BigDecimal otherFeeAmount) {
        this(customerId,agentId,sourceOrderId,tradeType,currencyCode,plannedShipDate,discountAmount,taxAmount,freightAmount,
                depositRequiredAmount,shipmentRequiredAmount,remark,document,items,otherFeeAmount,List.of());
    }
    public PiCreateRequest(Long customerId,Long agentId,Long sourceOrderId,String tradeType,String currencyCode,LocalDate plannedShipDate,
            BigDecimal discountAmount,BigDecimal taxAmount,BigDecimal freightAmount,BigDecimal depositRequiredAmount,
            BigDecimal shipmentRequiredAmount,String remark,PiDocumentSnapshot document,List<PiItemRequest> items) {
        this(customerId,agentId,sourceOrderId,tradeType,currencyCode,plannedShipDate,discountAmount,taxAmount,freightAmount,
                depositRequiredAmount,shipmentRequiredAmount,remark,document,items,null);
    }
}

