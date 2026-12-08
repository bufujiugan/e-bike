package com.bike.server.stock;

import static org.assertj.core.api.Assertions.*;
import com.bike.server.common.BusinessException;
import com.bike.server.lock.SkuLockRequest;
import com.bike.server.lock.InventoryLockService;
import com.bike.server.lock.InventoryLockService.CustomerLockBatchRequest;
import com.bike.server.lock.InventoryLockService.CustomerLockItem;
import com.bike.server.lock.InventoryLockServiceImpl;
import com.bike.server.customer.CustomerPortalService;
import com.bike.server.pi.*;
import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

@EnabledIfEnvironmentVariable(named="BIKE_MYSQL_TEST_URL",matches=".+")
class PiConversionMysqlTest {
    @Test void customerLocksExactSkuAndPiKeepsSpecificationAndRequirement() throws Exception {
        try (var f = new SkuCommitmentMysqlTest.Fixture(true)) {
            var service = customerLockService(f);
            f.addVehicle(103, 10);
            var request = new com.bike.server.lock.InventoryLockService.CustomerLockRequest("agent-red", 4, 2, "单独包装", 10L);
            java.util.function.Function<com.bike.server.lock.InventoryLockService.CustomerLockRequest,
                    com.bike.server.lock.InventoryLockService.CustomerLockReceipt> submit = input -> f.tx(() -> {
                var auth = new org.springframework.security.authentication.UsernamePasswordAuthenticationToken("agent", null, List.of(
                        new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_WEB_AGENT"),
                        new org.springframework.security.core.authority.SimpleGrantedAuthority("PERM_AGENT_LOCK_WRITE")));
                auth.setDetails(new com.bike.server.auth.UserAuthRecord(9L, "agent", "", "AGENT", 9L, null, true));
                org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(auth);
                return service.lockCustomerInventory(input);
            });
            assertThat(f.tx(() -> service.listLockableSkus(4))).extracting(option -> option.skuCode()).containsExactly("BLUE", "RED");
            code(() -> submit.apply(new com.bike.server.lock.InventoryLockService.CustomerLockRequest("missing",4,1)), "LOCK_SKU_REQUIRED");
            code(() -> submit.apply(new com.bike.server.lock.InventoryLockService.CustomerLockRequest("wrong",4,1,null,12L)), "LOCK_SKU_MISMATCH");
            var receipt = submit.apply(request);
            assertThat(submit.apply(request)).isEqualTo(receipt);
            code(() -> submit.apply(new com.bike.server.lock.InventoryLockService.CustomerLockRequest("agent-red",4,2,"单独包装",11L)), "INVENTORY_LOCK_REQUEST_CONFLICT");
            code(() -> submit.apply(new com.bike.server.lock.InventoryLockService.CustomerLockRequest("another-red",4,1,null,10L)), "INVENTORY_NOT_ENOUGH");
            assertThat(f.tx(() -> service.listLockableSkus(4))).extracting(option -> option.skuCode()).containsExactly("BLUE");
            var lock = f.lockMapper.selectByNo(receipt.lockNo());
            assertThat(lock.getSkuCode()).isEqualTo("RED");
            assertThat(f.lockMapper.selectConvertibleSources(lock.getId(), null)).extracting(row -> row.getId()).containsExactly(lock.getId());
            var doc = new PiDocumentSnapshot("卖方",null,null,null,null,null,null,null,"预付","客户自提","DOMESTIC","1");
            java.util.function.LongFunction<PiConversionRequest> convert = sku -> new PiConversionRequest("pi-red",
                    List.of(new PiConversionRequest.Source(lock.getId(), 1)),new PiCreateRequest(1L,9L,null,"DOMESTIC","CNY",
                    null,null,null,null,BigDecimal.TEN,new BigDecimal("100"),null,doc,List.of(item(sku))));
            code(() -> f.tx(() -> f.piConversion.convert(convert.apply(11))), "ORDER_SKU_MISMATCH");
            var pi = f.tx(() -> f.piConversion.convert(convert.apply(10)));
            assertThat(pi.getRemark()).isEqualTo("单独包装");
            assertThat(f.lockMapper.selectByNo(receipt.lockNo()).getConvertedQty()).isEqualTo(1);
        }
    }

    private InventoryLockServiceImpl customerLockService(SkuCommitmentMysqlTest.Fixture f) throws Exception {
        try (var stream = org.apache.ibatis.io.Resources.getResourceAsStream("db/migration/V72__customer_sku_lock_scope.sql")) {
            var migration = new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            f.jdbc.execute(migration.replace("bike_inventory_lock", f.prefix + "inventory_lock")
                    .replace("ck_lock_scope", f.prefix + "ck_lock_scope")
                    .replace("ck_inventory_lock_owner_sku", f.prefix + "ck_inventory_lock_owner_sku"));
        }
        var service = new com.bike.server.lock.InventoryLockServiceImpl(f.lockMapper);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "guard", f.guard);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "skuInventory", f.inventory);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "lockRequests", f.session.getMapper(com.bike.server.lock.SkuLockMapper.class));
        return service;
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void customerSubmitsTwoModelsTogetherAndRetriesTheSameBatch(boolean convertToPi) throws Exception {
        try (var f = new SkuCommitmentMysqlTest.Fixture(true)) {
            var service = customerLockService(f);
            var portal = org.mockito.Mockito.mock(CustomerPortalService.class);
            org.mockito.Mockito.when(portal.getCompany()).thenReturn(new CustomerPortalService.Company(1, "客户"));
            org.springframework.test.util.ReflectionTestUtils.setField(service, "customerPortal", portal);
            f.addVehicle(104, 12);
            f.exec("UPDATE @vehicle SET model_id=5 WHERE id=104");
            java.util.function.Function<CustomerLockBatchRequest, InventoryLockService.CustomerLockBatchReceipt> submit =
                    request -> f.tx(() -> {
                        var auth = org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated(
                                "customer", null, List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_WEB_CUSTOMER")));
                        auth.setDetails(new com.bike.server.auth.UserAuthRecord(7L, "customer", "", "CUSTOMER", null, null, true));
                        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(auth);
                        return service.lockCustomerInventoryBatch(request);
                    });
            var cityBike = new CustomerLockItem(4, 10, 1);
            var mountainBike = new CustomerLockItem(5, 12, 1);
            var shortage = new CustomerLockBatchRequest("both", List.of(cityBike, new CustomerLockItem(5, 12, 2)), null);
            code(() -> submit.apply(shortage), "INVENTORY_NOT_ENOUGH");
            assertThat(f.scalar("SELECT COUNT(*) FROM @inventory_lock")).isZero();
            assertThat(f.scalar("SELECT COUNT(*) FROM @sku_lock_request")).isZero();
            var receipt = submit.apply(new CustomerLockBatchRequest("both", List.of(mountainBike, cityBike), null));
            assertThat(receipt.locks()).hasSize(2);
            assertThat(receipt.locks().getFirst().expireTime()).isEqualTo(receipt.locks().getLast().expireTime());
            assertThat(receipt.locks().getFirst().lockNo()).isNotEqualTo(receipt.locks().getLast().lockNo());
            assertThat(submit.apply(new CustomerLockBatchRequest("both", List.of(cityBike, mountainBike), null))).isEqualTo(receipt);
            code(() -> submit.apply(shortage), "INVENTORY_LOCK_REQUEST_CONFLICT");
            assertThat(f.scalar("SELECT COUNT(DISTINCT lock_request_id) FROM @inventory_lock")).isEqualTo(1);
            assertThat(f.scalar("SELECT COUNT(*) FROM @inventory_lock WHERE customer_id=1")).isEqualTo(2);
            var first = f.lockMapper.selectByNo(receipt.locks().getFirst().lockNo());
            var second = f.lockMapper.selectByNo(receipt.locks().getLast().lockNo());
            assertThat(first.getWholeBatchId()).isEqualTo(second.getWholeBatchId()).isNotNull();
            assertThat(f.tx(() -> f.skuOrderService.sources(second.getId(), null))).hasSize(2);
            var mapper = f.session.getMapper(com.bike.server.customer.CustomerPortalMapper.class);
            var staff = new com.bike.server.customer.CustomerPortalServiceImpl(mapper,
                    org.mockito.Mockito.mock(com.bike.server.system.UserMapper.class), f.orders,
                    org.mockito.Mockito.mock(com.bike.server.common.CustomerScopeAccess.class), null);
            var notices = f.tx(staff::listUnreadInventoryLocks);
            assertThat(notices).singleElement().satisfies(notice -> {
                assertThat(notice.batchNo()).isEqualTo(receipt.batchNo());
                assertThat(notice.lines()).extracting(CustomerPortalService.InventoryLockLine::skuCode).containsExactly("RED","GREEN");
            });
            f.tx(() -> { staff.acknowledgeInventoryLock(second.getId()); return null; });
            assertThat(f.tx(staff::listUnreadInventoryLocks)).isEmpty();
            assertThat(mapper.selectUnreadInventoryLocks(99L, null)).hasSize(2);
            var sources = List.of(new com.bike.server.order.DomesticSkuOrderRequest.Source(first.getId(), 1),
                    new com.bike.server.order.DomesticSkuOrderRequest.Source(second.getId(), 1));
            var incomplete = new com.bike.server.order.DomesticSkuOrderRequest("split", 1L, null, null, null, null, null,
                    List.of(), List.of(sources.getFirst()));
            code(() -> f.tx(() -> f.skuOrderService.create(incomplete)), "LOCK_BATCH_INCOMPLETE");
            if (convertToPi) {
                var document = new PiDocumentSnapshot("卖方",null,null,null,null,null,null,null,"预付","客户自提","DOMESTIC","1");
                var request = new PiConversionRequest("both-pi", sources.stream().map(line ->
                        new PiConversionRequest.Source(line.lockId(), line.quantity())).toList(),
                        new PiCreateRequest(1L,null,null,"DOMESTIC","CNY",null,null,null,null,BigDecimal.TEN,
                                new BigDecimal("200"),null,document,List.of(item(10),item(12))));
                var pi = f.tx(() -> f.piConversion.convert(request));
                assertThat(order(pi, 10)).isEqualTo(order(pi, 12));
                assertThat(f.tx(() -> f.piConversion.convert(request)).getId()).isEqualTo(pi.getId());
                f.tx(() -> f.pis.confirm(pi.getId()));
                f.tx(() -> f.pis.recordPayment(pi.getId(), new PiPaymentRequest("both-paid",
                        new BigDecimal("200"), "CNY", null, null, null)));
                f.tx(() -> f.pis.release(pi.getId(), new PiReleaseRequest("整批放行")));
                f.tx(() -> f.stock.stockOut(new StockOutRequest(1L, order(pi, 10), List.of("QR100", "QR104"))));
                assertThat(f.tx(() -> f.pis.get(pi.getId())).getFulfillment())
                        .hasSize(2).allSatisfy(line -> assertThat(line.shippedQty()).isEqualTo(1));
            } else {
                var request = new com.bike.server.order.DomesticSkuOrderRequest("both-domestic", 1L, null, null, null,
                        null, null, List.of(), sources);
                var order = f.tx(() -> f.skuOrderService.create(request));
                assertThat(f.tx(() -> f.skuOrderService.create(request)).getId()).isEqualTo(order.getId());
            }
            assertThat(f.scalar("SELECT COUNT(*) FROM @sales_order")).isEqualTo(1);
            assertThat(f.scalar("SELECT COUNT(*) FROM @domestic_order_lock_source")).isEqualTo(2);
            assertThat(f.scalar("SELECT COUNT(*) FROM @inventory_lock WHERE status='CONVERTED'")).isEqualTo(2);
        }
    }

    @Test void modelLockSelectsAnAvailableSkuAndPreservesItsOriginalHold() throws Exception {
        try (var f = new SkuCommitmentMysqlTest.Fixture(true)) {
            f.legacyLock(2);
            long lockId = f.scalar("SELECT id FROM @inventory_lock WHERE lock_no='LEGACY'");
            f.exec("INSERT INTO @sku_lock_request(operator_id,request_id,payload_hash) VALUES(1,'customer-model','test')");
            f.exec("UPDATE @inventory_lock SET remark='Red frame, individual cartons',lock_request_id=(SELECT id FROM @sku_lock_request WHERE request_id='customer-model') WHERE id=" + lockId);
            var options = f.tx(() -> f.piConversion.listModelLockSkuOptions(lockId));
            assertThat(options).allSatisfy(row -> assertThat(row.get("customerRequirement")).isEqualTo("Red frame, individual cartons"));
            assertThat(options).extracting(row -> row.get("skuCode")).containsExactly("BLUE", "RED");
            var doc = new PiDocumentSnapshot("卖方",null,null,null,null,null,null,null,"预付","客户自提","DOMESTIC","1");
            var sources = List.of(new PiConversionRequest.Source(lockId, 1));
            java.util.function.LongFunction<PiConversionRequest> chooseSku = sku -> new PiConversionRequest("model-" + sku, sources,
                    new PiCreateRequest(1L,9L,null,"DOMESTIC","CNY",null,null,null,null,BigDecimal.TEN,
                            new BigDecimal("100"),null,doc,List.of(item(sku))));
            code(() -> f.tx(() -> f.piConversion.convert(chooseSku.apply(12))), "ORDER_SKU_MISMATCH");
            var request = chooseSku.apply(10);
            var json = new com.fasterxml.jackson.databind.ObjectMapper().findAndRegisterModules();
            var form = json.valueToTree(request);
            f.exec("INSERT INTO @warehouse VALUES(2,'缺货仓','ENABLED')");
            var terms = ((com.fasterxml.jackson.databind.node.ObjectNode)form.at("/pi/document")).putObject("business");
            terms.put("warehouseId", 2).put("domesticShipment", false).put("collectionEntity", "GUANGTA");
            var wrongWarehouse = json.treeToValue(form, PiConversionRequest.class);
            code(() -> f.tx(() -> f.piConversion.convert(wrongWarehouse)), "PI_WAREHOUSE_STOCK_SHORTAGE");
            assertThat(f.scalar("SELECT converted_qty FROM @inventory_lock WHERE id=" + lockId)).isZero();
            assertThat(f.scalar("SELECT COUNT(*) FROM @sales_order")).isZero();
            terms.put("warehouseId", 1);
            var stockedWarehouse = json.treeToValue(form, PiConversionRequest.class);
            var pi = f.tx(() -> f.piConversion.convert(stockedWarehouse));
            assertThat(f.tx(() -> f.pis.get(pi.getId())).getRemark()).isEqualTo("Red frame, individual cartons");
            assertThat(f.tx(() -> f.piConversion.convert(stockedWarehouse)).getId()).isEqualTo(pi.getId());
            assertThat(f.scalar("SELECT converted_qty FROM @inventory_lock WHERE id=" + lockId)).isEqualTo(1);
            assertThat(f.scalar("SELECT COUNT(*) FROM @domestic_order_lock_source s JOIN @inventory_lock l ON l.id=s.lock_id WHERE l.id=" + lockId + " AND s.sku_id=10 AND s.expires_at=l.expire_time")).isEqualTo(1);
            assertThat(f.tx(() -> f.piConversion.listModelLockSkuOptions(lockId))).extracting(row -> row.get("skuCode")).containsExactly("BLUE");
            code(() -> f.tx(() -> f.piConversion.convert(new PiConversionRequest("second-red", sources, request.pi()))), "SKU_INVENTORY_NOT_ENOUGH");
            f.exec("UPDATE @inventory_lock SET expire_time=DATE_SUB(NOW(3),INTERVAL 1 SECOND) WHERE id=" + lockId);
            code(() -> f.tx(() -> f.piConversion.convert(chooseSku.apply(11))), "INVENTORY_LOCK_EXPIRED");
            assertThat(f.scalar("SELECT COUNT(*) FROM @pi")).isEqualTo(1);
        }
    }

    @Test void preRevisionSourcesConversionHashStillAcceptsTheOriginalRetryAfterUpgrade() throws Exception {
        try(var f=new SkuCommitmentMysqlTest.Fixture(true)) {
            var request=request(f);var draft=f.tx(()->f.piConversion.convert(request));
            var json=new com.fasterxml.jackson.databind.ObjectMapper().findAndRegisterModules();
            var normalized=new PiConversionRequest(request.requestId(),request.sources().stream()
                    .sorted(Comparator.comparingLong(PiConversionRequest.Source::lockId)).toList(),request.pi());
            // Preserve the original numeric spelling: a JsonNode round trip can change BigDecimal scale.
            String legacy=json.writeValueAsString(normalized).replace(",\"revisionSources\":[]", "");
            assertThat(legacy).doesNotContain("revisionSources");
            String legacyHash=HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(legacy.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            f.exec("UPDATE @pi_conversion_request SET payload_hash='"+legacyHash+"'");
            assertThat(f.tx(()->f.piConversion.convert(request)).getId()).isEqualTo(draft.getId());
            assertThat(f.scalar("SELECT COUNT(*) FROM @sales_order")).isEqualTo(1);
        }
    }
    @Test void differentModelsConvertAndPayTogetherButRemainExactSkuOrders() throws Exception {
        try(var f=new SkuCommitmentMysqlTest.Fixture(true)) {
            var request=request(f);
            PiView draft=f.tx(()->f.piConversion.convert(request));
            assertThat(draft.getSourceOrderId()).isNull();assertThat(draft.getSeriesId()).isNotNull();
            assertThat(draft.getFulfillment()).hasSize(2).allSatisfy(line->{assertThat(line.status()).isEqualTo("DRAFT");assertThat(line.remainingQty()).isEqualTo(1);});
            assertThat(f.scalar("SELECT COUNT(*) FROM @sales_order")).isEqualTo(1);
            assertThat(f.tx(()->f.piConversion.convert(request)).getId()).isEqualTo(draft.getId());
            long red=order(draft,10),green=order(draft,12);
            assertThat(red).isEqualTo(green);
            code(()->f.tx(()->f.stock.stockOut(new StockOutRequest(1L,red,List.of("QR100")))),"INVALID_STATUS_TRANSITION");
            f.tx(()->f.pis.confirm(draft.getId()));
            code(()->f.tx(()->f.stock.stockOut(new StockOutRequest(1L,red,List.of("QR100")))),"PI_SHIPMENT_NOT_RELEASED");
            var paid=f.tx(()->f.pis.recordPayment(draft.getId(),new PiPaymentRequest("receipt-one",new BigDecimal("200"),"CNY",null,null,null)));
            assertThat(paid.getPaidAmount()).isEqualByComparingTo("200");
            assertThat(paid.getFulfillment()).allSatisfy(line->assertThat(line.reservationStatus()).isEqualTo("PAID_HELD"));
            assertThat(f.scalar("SELECT COUNT(*) FROM @pi_payment")).isEqualTo(1);
            code(()->f.tx(()->f.stock.stockOut(new StockOutRequest(1L,green,List.of("QR120")))),"PI_SHIPMENT_NOT_RELEASED");
            f.tx(()->f.pis.release(draft.getId(),new PiReleaseRequest("核实200元")));
            f.tx(()->f.stock.stockOut(new StockOutRequest(1L,red,List.of("QR100"))));
            f.tx(()->f.stock.stockOut(new StockOutRequest(1L,green,List.of("QR120"))));
            assertThat(f.tx(()->f.pis.get(draft.getId())).getFulfillment()).allSatisfy(line->{assertThat(line.shippedQty()).isEqualTo(1);assertThat(line.remainingQty()).isZero();});
        }
    }
    @Test void latePiValidationFailureRollsBackEveryOrderLockAndAudit() throws Exception {
        try(var f=new SkuCommitmentMysqlTest.Fixture(true)) {
            var original=request(f);var p=original.pi();
            var invalid=new PiCreateRequest(p.customerId(),p.agentId(),null,p.tradeType(),p.currencyCode(),null,null,null,null,
                    new BigDecimal("999"),new BigDecimal("999"),null,p.document(),p.items());
            long audits=f.scalar("SELECT COUNT(*) FROM @operation_log");
            code(()->f.tx(()->f.piConversion.convert(new PiConversionRequest(original.requestId(),original.sources(),invalid))),"AMOUNT_INVALID");
            assertThat(f.scalar("SELECT COUNT(*) FROM @sales_order")).isZero();
            assertThat(f.scalar("SELECT SUM(converted_qty) FROM @inventory_lock")).isZero();
            assertThat(f.scalar("SELECT COUNT(*) FROM @pi")).isZero();
            assertThat(f.scalar("SELECT COUNT(*) FROM @operation_log")).isEqualTo(audits);
            assertThat(f.tx(()->f.piConversion.convert(original)).getFulfillment()).hasSize(2);
        }
    }
    @Test void retriesAreDurableAndConcurrentRequestsCannotConsumeTheSameLocksTwice() throws Exception {
        try(var f=new SkuCommitmentMysqlTest.Fixture(true);var pool=Executors.newFixedThreadPool(2)) {
            var request=request(f);var start=new CountDownLatch(1);
            Callable<PiView> work=()->{start.await();return f.tx(()->f.piConversion.convert(request));};
            var one=pool.submit(work);var two=pool.submit(work);start.countDown();
            assertThat(one.get(15,TimeUnit.SECONDS).getId()).isEqualTo(two.get(15,TimeUnit.SECONDS).getId());
            assertThat(f.scalar("SELECT COUNT(*) FROM @pi_conversion_request")).isEqualTo(1);
            assertThat(f.scalar("SELECT COUNT(*) FROM @sales_order")).isEqualTo(1);
            code(()->f.tx(()->f.piConversion.convert(new PiConversionRequest("different-request",request.sources(),request.pi()))),"INVENTORY_LOCK_CONFLICT");
            var changed=new PiConversionRequest(request.requestId(),List.of(new PiConversionRequest.Source(request.sources().getFirst().lockId(),2)),request.pi());
            code(()->f.tx(()->f.piConversion.convert(changed)),"PI_CONVERSION_CONFLICT");
        }
    }
    @Test void linkedDraftCannotSwapSkuOrCustomerAndCancellationReleasesAllCommitments() throws Exception {
        try(var f=new SkuCommitmentMysqlTest.Fixture(true)) {
            var request=request(f);var pi=f.tx(()->f.piConversion.convert(request));var p=request.pi();
            var swap=new PiCreateRequest(1L,null,null,"DOMESTIC","CNY",null,null,null,null,p.depositRequiredAmount(),p.shipmentRequiredAmount(),null,p.document(),List.of(item(11),item(12)));
            code(()->f.tx(()->f.pis.update(pi.getId(),swap)),"ORDER_SKU_MISMATCH");
            var customer=new PiCreateRequest(2L,null,null,"DOMESTIC","CNY",null,null,null,null,p.depositRequiredAmount(),p.shipmentRequiredAmount(),null,p.document(),p.items());
            code(()->f.tx(()->f.pis.update(pi.getId(),customer)),"LOCK_CUSTOMER_MISMATCH");
            var cancelled=f.tx(()->f.pis.cancel(pi.getId(),new PiCancelRequest("客户取消")));
            assertThat(cancelled.getFulfillment()).allSatisfy(line->{assertThat(line.closedQty()).isEqualTo(1);assertThat(line.remainingQty()).isZero();});
            assertThat(f.reservations.snapshot(4,0).getCommittedQty()).isZero();assertThat(f.reservations.snapshot(5,0).getCommittedQty()).isZero();
        }
    }
    static PiConversionRequest request(SkuCommitmentMysqlTest.Fixture f) {
        f.addVehicle(120,12);f.exec("UPDATE @vehicle SET model_id=5 WHERE id=120");
        var locks=f.tx(()->f.locks.create(new SkuLockRequest("source-locks",1L,null,null,null,List.of(new SkuLockRequest.Item(10,1),new SkuLockRequest.Item(12,1)))));
        var doc=new PiDocumentSnapshot("卖方",null,null,null,null,null,null,null,"收50保留/收200发货","客户自提","DOMESTIC","1");
        var pi=new PiCreateRequest(1L,null,null,"DOMESTIC","CNY",null,null,null,null,new BigDecimal("50"),new BigDecimal("200"),null,doc,List.of(item(10),item(12)));
        return new PiConversionRequest("convert-request",locks.stream().map(l->new PiConversionRequest.Source(l.getId(),1)).toList(),pi);
    }
    private static PiItemRequest item(long id){return new PiItemRequest(id,1,new BigDecimal("100"),null,null);}
    private static long order(PiView pi,long sku){return pi.getFulfillment().stream().filter(line->Objects.equals(line.skuId(),sku)).findFirst().orElseThrow().orderId();}
    private static void code(Supplier<?> work,String code){assertThatThrownBy(work::get).isInstanceOfSatisfying(BusinessException.class,e->assertThat(e.getCode()).isEqualTo(code));}
}
