package com.bike.server.order;

import com.bike.server.common.ApiResponse;
import jakarta.validation.Valid;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/orders/{orderId}/fulfillment")
public class DomesticFulfillmentController {
    private final DomesticFulfillmentService fulfillment;

    public DomesticFulfillmentController(DomesticFulfillmentService fulfillment) {
        this.fulfillment = fulfillment;
    }

    @GetMapping
    public ApiResponse<DomesticFulfillmentService.Workflow> getWorkflow(@PathVariable long orderId) {
        return ApiResponse.success(fulfillment.getWorkflow(orderId));
    }

    @PutMapping("/steps/{stepCode}")
    public ApiResponse<Void> confirmStep(@PathVariable long orderId, @PathVariable String stepCode) {
        fulfillment.confirmStep(orderId, stepCode);
        return ApiResponse.success("履约进度已保存", null);
    }

    @PostMapping("/waybills")
    public ApiResponse<Void> registerWaybill(@PathVariable long orderId, @Valid @RequestBody DomesticFulfillmentService.Waybill waybill) {
        fulfillment.registerWaybill(orderId, waybill);
        return ApiResponse.success("快递单号已保存", null);
    }

    @PostMapping(value = "/receipts/batch", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<?> uploadReceipts(@PathVariable long orderId, @RequestParam java.util.List<String> requestIds,
            @RequestPart("files") java.util.List<MultipartFile> files, org.springframework.web.multipart.MultipartHttpServletRequest request) {
        return ApiResponse.success(com.bike.server.common.AttachmentBatch.upload(requestIds, files, request, (requestId, file) -> {
            fulfillment.uploadReceipt(orderId, file);
            return true;
        }));
    }

    @GetMapping("/receipts/{receiptId}")
    public ResponseEntity<byte[]> downloadReceipt(@PathVariable long orderId, @PathVariable String receiptId) {
        var receipt = fulfillment.downloadReceipt(orderId, receiptId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(receipt.fileName(), StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.parseMediaType(receipt.contentType())).body(receipt.bytes());
    }
}
