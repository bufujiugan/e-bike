package com.bike.server.order;

import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface DomesticFulfillmentMapper {
    record StoredReceipt(String fileName, String objectKey, String contentType, long fileSize, String sha256, long createdBy) {}
    List<String> listCompletedSteps(long orderId);
    List<DomesticFulfillmentService.Waybill> listWaybills(long orderId);
    List<DomesticFulfillmentService.Receipt> listReceipts(long orderId);
    StoredReceipt selectReceipt(@Param("orderId") long orderId, @Param("receiptId") String receiptId);
    int insertStep(@Param("orderId") long orderId, @Param("stepCode") String stepCode, @Param("operatorId") long operatorId);
    int insertWaybill(@Param("orderId") long orderId, @Param("waybill") DomesticFulfillmentService.Waybill waybill, @Param("operatorId") long operatorId);
    boolean existsReceipt(@Param("orderId") long orderId, @Param("sha256") String sha256);
    int insertReceipt(@Param("orderId") long orderId, @Param("receiptId") String receiptId, @Param("objectKey") String objectKey, @Param("sha256") String sha256);
}
