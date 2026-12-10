package com.bike.server.order;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface OrderMapper {
    List<SalesOrderView> selectPage(@Param("keyword") String keyword, @Param("status") String status, @Param("agentId") Long agentId, @Param("salesTypes") List<String> salesTypes, @Param("offset") long offset, @Param("limit") long limit, @Param("completedPiIds") List<Long> completedPiIds);
    default List<SalesOrderView> selectPage(String keyword, String status, Long agentId, List<String> salesTypes, long offset, long limit) { return selectPage(keyword, status, agentId, salesTypes, offset, limit, List.of()); }
    long count(@Param("keyword") String keyword, @Param("status") String status, @Param("agentId") Long agentId, @Param("salesTypes") List<String> salesTypes, @Param("completedPiIds") List<Long> completedPiIds);
    default long count(String keyword, String status, Long agentId, List<String> salesTypes) { return count(keyword, status, agentId, salesTypes, List.of()); }
    default List<SalesOrderView> selectPage(String keyword, String status, Long agentId, long offset, long limit) { return selectPage(keyword, status, agentId, null, offset, limit); }
    default long count(String keyword, String status, Long agentId) { return count(keyword, status, agentId, null); }
    boolean isCustomerOrderWithoutFactoryLink(@Param("id") long id);
    int updateSalesChannel(@Param("id") long id, @Param("channel") OrderSalesChannel channel, @Param("salesType") String salesType);
    int assignSalesType(@Param("id") long id, @Param("salesType") String salesType);
    SalesOrderView selectById(@Param("id") long id);
    SalesOrderView selectByNo(@Param("orderNo") String orderNo);
    List<OrderVehicleView> selectShippedVehicles(@Param("orderId") long orderId);
    List<OrderDispatchNote> selectDispatchNotes(@Param("orderId") long orderId);
    int updateTransport(@Param("id") long id, @Param("arrangement") String arrangement, @Param("remark") String remark);
    List<OrderOperationView> selectOrderOperations(@Param("orderId") long orderId, @Param("orderNo") String orderNo);
    int insertOrder(@Param("orderNo") String orderNo, @Param("request") SalesOrderCreateRequest request, @Param("createdBy") Long createdBy);
    int insertItem(@Param("orderNo") String orderNo, @Param("request") SalesOrderCreateRequest request);
    int updateOrder(@Param("id") long id, @Param("request") SalesOrderCreateRequest request);
    int updateItem(@Param("orderId") long orderId, @Param("request") SalesOrderCreateRequest request);
    int updateStatus(@Param("id") long id, @Param("status") String status);
    int increaseShipped(@Param("orderId") long orderId, @Param("qty") int qty);
    int decreaseShipped(@Param("orderId") long orderId, @Param("qty") int qty);
    SalesOrderView selectForUpdate(@Param("id") long id);
    int countEnabledCustomer(@Param("customerId") long customerId);
    int countEnabledModel(@Param("modelId") long modelId);
    int countEnabledAgent(@Param("agentId") long agentId);
    int insertOperationLog(@Param("businessType") String businessType, @Param("businessId") String businessId, @Param("action") String action, @Param("operatorId") Long operatorId, @Param("operatorName") String operatorName, @Param("beforeStatus") String beforeStatus, @Param("afterStatus") String afterStatus, @Param("clientIp") String clientIp, @Param("remark") String remark);
}
