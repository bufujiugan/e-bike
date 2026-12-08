package com.bike.server.common;

import static org.mockito.Mockito.*;
import org.springframework.test.util.ReflectionTestUtils;

/** Existing business tests isolate customer scope; dedicated scope tests use the real mapper and service. */
public final class CustomerScopeTestSupport {
    private CustomerScopeTestSupport() {}
    public static <T> T isolated(T service) {
        ReflectionTestUtils.setField(service,"customerScope",mock(CustomerScopeAccess.class));
        if (service instanceof com.bike.server.module.ModuleServiceImpl || service instanceof com.bike.server.order.OrderServiceImpl) {
            ReflectionTestUtils.setField(service, "piWorkflow", mock(com.bike.server.pi.PiWorkflowService.class));
        }
        if (service instanceof com.bike.server.pi.PiServiceImpl) {
            ReflectionTestUtils.setField(service, "workflow", mock(com.bike.server.pi.PiWorkflowService.class));
        }
        if (service instanceof com.bike.server.stock.StockServiceImpl) {
            ReflectionTestUtils.setField(service, "dispatchNotifications",
                    mock(com.bike.server.notification.DispatchNotificationService.class));
        }
        if(service instanceof com.bike.server.pi.PiReceiptAttachmentService) {
            var pis=mock(com.bike.server.pi.PiMapper.class);
            when(pis.selectById(anyLong())).thenReturn(new com.bike.server.pi.PiView());
            ReflectionTestUtils.setField(service,"pis",pis);
        }
        return service;
    }
}
