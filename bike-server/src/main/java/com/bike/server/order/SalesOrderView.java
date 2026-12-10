package com.bike.server.order;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

public class SalesOrderView {
    /** 生效销售类型（含历史 PI 推断）；为空表示待选类型。 */
    private String salesType;
    /** 经办人明确选择并保存的销售类型；历史推断时为空。 */
    private String selectedSalesType;
    public String getSalesType() { return salesType; }
    public void setSalesType(String value) { salesType = value; }
    public String getSelectedSalesType() { return selectedSalesType; }
    public void setSelectedSalesType(String value) { selectedSalesType = value; }
    private OrderSalesChannel selectedSalesChannel;
    private boolean requiresChannelSelection;
    public OrderSalesChannel getSelectedSalesChannel() { return selectedSalesChannel; }
    public void setSelectedSalesChannel(OrderSalesChannel value) { selectedSalesChannel = value; }
    public boolean isRequiresChannelSelection() { return requiresChannelSelection; }
    public void setRequiresChannelSelection(boolean value) { requiresChannelSelection = value; }
    private Boolean hasLinkedPi;
    public Boolean getHasLinkedPi() { return hasLinkedPi; }
    public void setHasLinkedPi(Boolean value) { hasLinkedPi = value; }
    private String purchaseContractParty;
    private String purchaseContractNo;
    public String getPurchaseContractParty() { return purchaseContractParty; }
    public void setPurchaseContractParty(String value) { purchaseContractParty = value; }
    public String getPurchaseContractNo() { return purchaseContractNo; }
    public void setPurchaseContractNo(String value) { purchaseContractNo = value; }
    private Long id;
    private String reservationStatus;
    private String reservationHoldMode;
    private LocalDateTime reservationHeldAt;
    public String getReservationStatus() { return reservationStatus; }
    public void setReservationStatus(String value) { reservationStatus = value; }
    public String getReservationHoldMode() { return reservationHoldMode; }
    public void setReservationHoldMode(String value) { reservationHoldMode = value; }
    public LocalDateTime getReservationHeldAt() { return reservationHeldAt; }
    public void setReservationHeldAt(LocalDateTime value) { reservationHeldAt = value; }
    private String sourceLockNo;
    private LocalDateTime reservationExpiresAt;
    private Integer reservedQty;
    private Integer sourceConvertedQty;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public Integer getSourceConvertedQty() { return sourceConvertedQty; }
    public void setSourceConvertedQty(Integer value) { sourceConvertedQty = value; }
    public String getSourceLockNo(){return sourceLockNo;} public void setSourceLockNo(String v){sourceLockNo=v;}
    public LocalDateTime getReservationExpiresAt(){return reservationExpiresAt;} public void setReservationExpiresAt(LocalDateTime v){reservationExpiresAt=v;}
    public Integer getReservedQty(){return reservedQty;} public void setReservedQty(Integer v){reservedQty=v;}
    private String orderNo;
    private Long customerId;
    private String customerName;
    private Long agentId;
    private String agentName;
    private Long modelId;
    private String modelName;
    private int orderQty;
    private int shippedQty;
    private String status;
    private LocalDate plannedShipDate;
    private String remark;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private List<OrderVehicleView> shippedVehicles = List.of();
    private List<OrderOperationView> operations;
    private String transportArrangement;
    private String transportRemark;
    private Map<String, String> dispatchNotes;
    private boolean domesticSkuOrder;
    private List<DomesticOrderLine> skuLines = List.of();
    private List<DomesticOrderLockSource> lockSources = List.of();

    public boolean isDomesticSkuOrder() { return domesticSkuOrder && SalesType.DOMESTIC.equals(salesType); }
    @com.fasterxml.jackson.annotation.JsonIgnore
    public boolean isSkuDetailOrder() { return domesticSkuOrder; }
    public void setDomesticSkuOrder(boolean value) { domesticSkuOrder = value; }
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public List<DomesticOrderLine> getSkuLines() { return skuLines; }
    public void setSkuLines(List<DomesticOrderLine> value) { skuLines = List.copyOf(value); }
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public List<DomesticOrderLockSource> getLockSources() { return lockSources; }
    public void setLockSources(List<DomesticOrderLockSource> value) { lockSources = List.copyOf(value); }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public String getTransportArrangement() { return transportArrangement; }
    public void setTransportArrangement(String value) { transportArrangement = value; }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public String getTransportRemark() { return transportRemark; }
    public void setTransportRemark(String value) { transportRemark = value; }

    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public Map<String, String> getDispatchNotes() { return dispatchNotes; }
    public void setDispatchNotes(Map<String, String> value) { dispatchNotes = Map.copyOf(value); }
    public Long getId(){return id;} public void setId(Long v){id=v;}
    public String getOrderNo(){return orderNo;} public void setOrderNo(String v){orderNo=v;}
    public Long getCustomerId(){return customerId;} public void setCustomerId(Long v){customerId=v;}
    public String getCustomerName(){return customerName;} public void setCustomerName(String v){customerName=v;}
    public Long getAgentId(){return agentId;} public void setAgentId(Long v){agentId=v;}
    public String getAgentName(){return agentName;} public void setAgentName(String v){agentName=v;}
    public Long getModelId(){return modelId;} public void setModelId(Long v){modelId=v;}
    public String getModelName(){return modelName;} public void setModelName(String v){modelName=v;}
    public int getOrderQty(){return orderQty;} public void setOrderQty(int v){orderQty=v;}
    public int getShippedQty(){return shippedQty;} public void setShippedQty(int v){shippedQty=v;}
    public String getStatus(){return status;} public void setStatus(String v){status=v;}
    public LocalDate getPlannedShipDate(){return plannedShipDate;} public void setPlannedShipDate(LocalDate v){plannedShipDate=v;}
    public String getRemark(){return remark;} public void setRemark(String v){remark=v;}
    public LocalDateTime getCreatedAt(){return createdAt;} public void setCreatedAt(LocalDateTime v){createdAt=v;}
    public LocalDateTime getUpdatedAt(){return updatedAt;} public void setUpdatedAt(LocalDateTime v){updatedAt=v;}
    public List<OrderVehicleView> getShippedVehicles(){return shippedVehicles;}
    public void setShippedVehicles(List<OrderVehicleView> v){shippedVehicles=v == null ? List.of() : List.copyOf(v);}
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public List<OrderOperationView> getOperations() { return operations; }
    public void setOperations(List<OrderOperationView> operations) { this.operations = List.copyOf(operations); }
}
