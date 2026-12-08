package com.bike.server.order;

import java.io.IOException;
import java.util.List;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.web.multipart.MultipartFile;

public interface DomesticFulfillmentService {
    record Step(String code, String title, boolean completed, boolean canConfirm) {}
    record Waybill(@NotBlank @Size(max = 100) String carrier, @NotBlank @Size(max = 100) String trackingNo) {}
    record Receipt(String id, String fileName, @com.fasterxml.jackson.annotation.JsonIgnore long createdBy) {}
    record Workflow(List<Step> steps, List<Waybill> waybills, List<Receipt> receipts) {}
    record Download(String fileName, String contentType, byte[] bytes) {}

    Workflow getWorkflow(long orderId);
    void confirmStep(long orderId, String stepCode);
    void registerWaybill(long orderId, Waybill waybill);
    void uploadReceipt(long orderId, MultipartFile file) throws IOException;
    Download downloadReceipt(long orderId, String receiptId);
}
