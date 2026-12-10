package com.bike.server.order;

import com.bike.server.common.ApiResponse;
import com.bike.server.common.PageResponse;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/orders")
public class OrderController {
    private final OrderService orderService;
    public OrderController(OrderService orderService){this.orderService=orderService;}
    @GetMapping public ApiResponse<PageResponse<SalesOrderView>> list(@RequestParam(required=false) String keyword,@RequestParam(required=false) String status,@RequestParam(required=false) String salesType,@RequestParam(defaultValue="1") long page,@RequestParam(defaultValue="20") long pageSize){return ApiResponse.success("查询成功",orderService.list(keyword,status,salesType,page,pageSize));}
    @PostMapping("/{id}/sales-type") public ApiResponse<SalesOrderView> assignSalesType(@PathVariable long id,@Valid @RequestBody SalesTypeRequest request){return ApiResponse.success("销售类型已确定",orderService.assignSalesType(id,request.salesType()));}
    public record SalesChannelRequest(@jakarta.validation.constraints.NotNull(message = "请选择销售渠道") OrderSalesChannel channel) {}
    @PostMapping("/{id}/sales-channel")
    public ApiResponse<SalesOrderView> confirmSalesChannel(@PathVariable long id, @Valid @RequestBody SalesChannelRequest request) {
        return ApiResponse.success("销售渠道已确定", orderService.confirmSalesChannel(id, request.channel()));
    }
    @GetMapping("/by-no/{orderNo}") public ApiResponse<SalesOrderView> getByNo(@PathVariable String orderNo){return ApiResponse.success("查询成功",orderService.getByNo(orderNo));}
    @GetMapping("/{id}") public ApiResponse<SalesOrderView> get(@PathVariable long id){return ApiResponse.success("查询成功",orderService.get(id));}
    @PostMapping public ApiResponse<SalesOrderView> create(@Valid @RequestBody SalesOrderCreateRequest request){return ApiResponse.success("创建成功",orderService.create(request));}
    @PutMapping("/{id}") public ApiResponse<SalesOrderView> update(@PathVariable long id,@Valid @RequestBody SalesOrderCreateRequest request){return ApiResponse.success("更新成功",orderService.update(id,request));}
    @PutMapping("/{id}/transport")
    public ApiResponse<SalesOrderView> updateTransport(@PathVariable long id, @Valid @RequestBody OrderTransportRequest request) {
        return ApiResponse.success("运输信息已保存", orderService.updateTransport(id, request));
    }
    @PostMapping("/{id}/confirm") public ApiResponse<SalesOrderView> confirm(@PathVariable long id){return ApiResponse.success("订单已确认",orderService.confirm(id));}
    @PostMapping("/{id}/cancel") public ApiResponse<SalesOrderView> cancel(@PathVariable long id,@RequestParam(required=false,defaultValue="业务作废") String reason){return ApiResponse.success("订单已作废",orderService.cancel(id,reason));}
}
