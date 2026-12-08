package com.bike.server.pi;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import com.bike.server.auth.UserAuthRecord;
import com.bike.server.common.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

class PiWorkflowServiceTest {
    private final PiMapper pis=mock(PiMapper.class);
    private final PiWorkflowMapper mapper=mock(PiWorkflowMapper.class);
    private final OperationLogMapper logs=mock(OperationLogMapper.class);
    private final PiBusinessService business=mock(PiBusinessService.class);
    private final ObjectMapper json=new ObjectMapper().findAndRegisterModules();
    private final PiWorkflowService service=CustomerScopeTestSupport.isolated(new PiWorkflowServiceImpl(pis,mapper,logs,json));
    private PiView pi;
    @BeforeEach void setup() throws Exception {
        var user=new UserAuthRecord(1L,"workflow-test","unused","INTERNAL",null,null,true);
        var authentication = new UsernamePasswordAuthenticationToken(user.username(),null,List.of(new SimpleGrantedAuthority("ROLE_SUPER_ADMIN")));
        authentication.setDetails(user);
        SecurityContextHolder.getContext().setAuthentication(authentication);
        ReflectionTestUtils.setField(service,"business",business);
        pi=new PiView();pi.setId(1L);pi.setSeriesId(1L);pi.setCustomerId(10L);pi.setStatus("CONFIRMED");pi.setPaidAmount(BigDecimal.ZERO);pi.setShipmentRequiredAmount(new BigDecimal("100"));
        pi.setDepositRequiredAmount(new BigDecimal("50"));
        when(pis.selectById(1L)).thenReturn(pi);when(pis.selectForUpdate(1L)).thenReturn(pi);
        when(business.document(1L)).thenReturn(json.readValue("{\"business\":{\"warehouseId\":1,\"domesticShipment\":true,\"collectionEntity\":\"GUANGTA\"}}",PiDocumentSnapshot.class));
        when(logs.insert(any(),any(),any(),any(),any(),any(),any(),any(),any())).thenReturn(1);
        when(mapper.complete(anyLong(),anyInt(),any(),any(),any())).thenReturn(1);
    }
    @AfterEach void cleanup(){SecurityContextHolder.clearContext();}
    @Test void manualProgressRequiresRealDispatchButNeverCreatesPaymentOrInventory() throws Exception {
        when(business.document(1L)).thenReturn(json.readValue("{\"business\":{\"warehouseId\":2,\"domesticShipment\":false,\"collectionEntity\":\"HONG_KONG\",\"workflowMode\":\"USER_CONFIRMED\"}}",PiDocumentSnapshot.class));
        when(business.allDispatched(1L)).thenReturn(true);
        service.complete(1L,"STOCK_DISPATCHED",new PiWorkflowRequest((String)null));
        service.complete(1L,"PAYMENT_SETTLED",new PiWorkflowRequest((String)null));
        verify(mapper).complete(eq(1L),eq(11),any(),isNull(),any());
        verify(mapper).complete(eq(1L),eq(20),any(),isNull(),any());
        verify(business,never()).reserveAfterPayment(any(),any());
        verify(business,never()).requireDocuments(anyLong());
        assertThat(pi.getPaidAmount()).isZero();
        assertThat(service.get(1L).steps()).extracting(PiWorkflowStepView::code).containsExactly("PI_CREATED","DOCUMENTS_READY","GOODS_PREPARED","FORWARDER_SELECTED","STOCK_DISPATCHED","PAYMENT_SETTLED","CASE_CLOSED");
    }
    @Test void manualProgressStillRequiresPublishedPi() throws Exception {
        when(business.document(1L)).thenReturn(json.readValue("{\"business\":{\"workflowMode\":\"USER_CONFIRMED\"}}",PiDocumentSnapshot.class));
        pi.setStatus("DRAFT");
        assertThatThrownBy(()->service.complete(1L,"DOCUMENTS_READY",new PiWorkflowRequest((String)null))).isInstanceOf(BusinessException.class).hasMessageContaining("确认 PI");
    }
    @Test void documentsPrecedePaymentAndProductionIsOptional() {
        var view=service.get(1L);
        assertThat(view.currentStep()).isEqualTo("DOCUMENTS_READY");
        assertThat(view.steps()).extracting(PiWorkflowStepView::code).containsExactly("PI_CREATED","DOCUMENTS_READY","PAYMENT_CONFIRMED","INVENTORY_RESERVED","PURCHASE_CONTRACT_READY","STOCK_DISPATCHED","FORWARDER_SELECTED","DOMESTIC_EXPRESS_BOOKED","WAREHOUSE_ARRIVED","TRACKING_RECORDED","CUSTOMER_RECEIVED");
    }
    @Test void partialPaymentCannotCompletePaymentStepEvenWithOldStoredCompletion() {
        pi.setPaymentStatus("PARTIAL");pi.setPaidAmount(BigDecimal.ONE);
        when(mapper.selectSteps(1L)).thenReturn(rows("DOCUMENTS_READY","PAYMENT_CONFIRMED"));
        var view=service.get(1L);assertThat(view.currentStep()).isEqualTo("PAYMENT_CONFIRMED");
    }
    @Test void recordsDocumentsBeforeAnyReceipt() {
        var request=new PiWorkflowRequest("已核对","SALE-1",true,true,false,null,null,null,null,null,null,null,null,null,null,null);
        service.complete(1L,"DOCUMENTS_READY",request);
        verify(mapper).complete(eq(1L),eq(3),any(),eq("已核对"),contains("SALE-1"));
    }
    @Test void domesticPurchaseContractCanBeRecordedBeforePayment() throws Exception {
        when(mapper.selectStepsForUpdate(1L)).thenReturn(rows("DOCUMENTS_READY"));
        var request=json.readValue("{\"purchaseContractParty\":\"SAVA\",\"purchaseContractNo\":\"BUY-1\"}",PiWorkflowRequest.class);
        service.complete(1L,"PURCHASE_CONTRACT_READY",request);
        verify(mapper).complete(eq(1L),eq(10),any(),any(),contains("BUY-1"));
    }
    @Test void foreignWarehouseDoesNotRequireDomesticPurchaseContract() throws Exception {
        when(business.document(1L)).thenReturn(json.readValue("{\"business\":{\"warehouseId\":2,\"domesticShipment\":false,\"collectionEntity\":\"HONG_KONG\"}}",PiDocumentSnapshot.class));
        assertThat(service.get(1L).steps().stream().filter(s->s.code().equals("PURCHASE_CONTRACT_READY")).findFirst().orElseThrow().status()).isEqualTo("COMPLETED");
    }
    @Test void stockCannotBeMarkedDispatchedByClickingComplete() {
        paid();when(mapper.selectStepsForUpdate(1L)).thenReturn(rows("DOCUMENTS_READY","PURCHASE_CONTRACT_READY"));
        assertThatThrownBy(()->service.complete(1L,"STOCK_DISPATCHED",new PiWorkflowRequest("确认"))).isInstanceOf(BusinessException.class).hasMessageContaining("尚未全部实际出库");
        verify(mapper,never()).complete(anyLong(),anyInt(),any(),any(),any());
    }
    @Test void customerForwarderCanRecordUnknownDomesticCarrierWithExplanation() throws Exception {
        paid();when(business.allDispatched(1L)).thenReturn(true);
        when(mapper.selectStepsForUpdate(1L)).thenReturn(rows("DOCUMENTS_READY","PURCHASE_CONTRACT_READY","FORWARDER_SELECTED"));
        service.complete(1L,"DOMESTIC_EXPRESS_BOOKED",new PiWorkflowRequest("客户自行安排送仓，暂无单号"));
        verify(mapper).complete(eq(1L),eq(6),any(),contains("客户自行安排"),any());
    }
    @Test void sellerForwarderRequiresCarrierTrackingAndPrice() throws Exception {
        paid();when(business.allDispatched(1L)).thenReturn(true);
        var rows=new ArrayList<>(rows("DOCUMENTS_READY","PURCHASE_CONTRACT_READY","FORWARDER_SELECTED"));
        rows.set(2,row("FORWARDER_SELECTED",forwarderJson("SELLER")));
        when(mapper.selectStepsForUpdate(1L)).thenReturn(rows);
        assertThatThrownBy(()->service.complete(1L,"DOMESTIC_EXPRESS_BOOKED",new PiWorkflowRequest("待安排"))).hasMessageContaining("承运商、单号及运费");
    }
    @Test void warehouseArrivalStoresTrackingNumberWithoutAttachment() throws Exception {
        prepareWarehouseArrival();
        var request=json.readValue("""
            {"warehouseArrivalDate":"2026-01-01","domesticTrackingNo":"  SF-ARRIVAL-001  "}
            """,PiWorkflowRequest.class);
        service.complete(1L,"WAREHOUSE_ARRIVED",request);
        var saved=org.mockito.ArgumentCaptor.forClass(String.class);
        verify(mapper).complete(eq(1L),eq(12),any(),any(),saved.capture());
        var details=json.readValue(saved.getValue(),PiWorkflowDetails.class);
        assertThat(details.domesticTrackingNo()).isEqualTo("SF-ARRIVAL-001");
        assertThat(details.warehouseArrivalDate()).isEqualTo(LocalDate.of(2026,1,1));
        assertThat(details.arrivalProof()).isNull();
        verify(business,never()).requireArrivalProof(anyLong(),any());
    }
    @Test void warehouseArrivalRejectsMissingOrBlankTrackingEvenWithAttachment() throws Exception {
        prepareWarehouseArrival();
        for(String trackingNumber:new String[]{null,"","   "}) {
            var payload=json.createObjectNode().put("warehouseArrivalDate","2026-01-01")
                .put("domesticTrackingNo",trackingNumber).put("arrivalProof","old-attachment");
            var request=json.treeToValue(payload,PiWorkflowRequest.class);
            assertThatThrownBy(()->service.complete(1L,"WAREHOUSE_ARRIVED",request))
                .isInstanceOfSatisfying(BusinessException.class,error->assertThat(error.getCode()).isEqualTo("PI_WORKFLOW_ARRIVAL_TRACKING_REQUIRED"));
        }
        verify(mapper,never()).complete(anyLong(),anyInt(),any(),any(),any());
    }
    @Test void warehouseArrivalStillRequiresActualArrivalDate() throws Exception {
        prepareWarehouseArrival();
        for(String arrivalDate:new String[]{null,LocalDate.now().plusDays(1).toString()}) {
            var payload=json.createObjectNode().put("warehouseArrivalDate",arrivalDate).put("domesticTrackingNo","SF-ARRIVAL-001");
            var request=json.treeToValue(payload,PiWorkflowRequest.class);
            assertThatThrownBy(()->service.complete(1L,"WAREHOUSE_ARRIVED",request))
                .isInstanceOfSatisfying(BusinessException.class,error->assertThat(error.getCode()).isEqualTo("PI_WORKFLOW_ARRIVAL_REQUIRED"));
        }
        verify(mapper,never()).complete(anyLong(),anyInt(),any(),any(),any());
    }
    @Test void historicalWarehouseArrivalWithAttachmentRemainsCompleted() {
        when(business.allDispatched(1L)).thenReturn(true);
        when(mapper.selectSteps(1L)).thenReturn(List.of(row("WAREHOUSE_ARRIVED","""
            {"warehouseArrivalDate":"2026-01-01","arrivalProof":"old-attachment"}
            """)));
        var arrival=service.get(1L).steps().stream().filter(step->step.code().equals("WAREHOUSE_ARRIVED")).findFirst().orElseThrow();
        assertThat(arrival.status()).isEqualTo("COMPLETED");
        assertThat(arrival.details().arrivalProof()).isEqualTo("old-attachment");
    }
    private void prepareWarehouseArrival() {
        paid();when(business.allDispatched(1L)).thenReturn(true);
        when(mapper.selectStepsForUpdate(1L)).thenReturn(rows("DOCUMENTS_READY","PURCHASE_CONTRACT_READY","FORWARDER_SELECTED","DOMESTIC_EXPRESS_BOOKED"));
    }
    @Test void receiptRequiresAllBatchesAndExplicitDate() {
        paid();when(business.allDispatched(1L)).thenReturn(true);when(business.allTracked(1L)).thenReturn(true);
        when(mapper.selectStepsForUpdate(1L)).thenReturn(rows("DOCUMENTS_READY","PURCHASE_CONTRACT_READY","FORWARDER_SELECTED","DOMESTIC_EXPRESS_BOOKED","WAREHOUSE_ARRIVED","TRACKING_RECORDED"));
        assertThatThrownBy(()->service.complete(1L,"CUSTOMER_RECEIVED",new PiWorkflowRequest("收到"))).hasMessageContaining("实际日期");
        when(business.allTracked(1L)).thenReturn(false);
        assertThat(service.get(1L).steps().stream().filter(s->s.code().equals("CUSTOMER_RECEIVED")).findFirst().orElseThrow().status()).isEqualTo("PENDING");
    }
    @Test void inventoryRetryUsesActualPaymentAndDoesNotStoreArtificialCompletion() {
        paid();when(business.hasReservedStock(pi)).thenReturn(false);when(business.reserveAfterPayment(pi,pi.getPaidAmount())).thenReturn(true);
        when(mapper.selectStepsForUpdate(1L)).thenReturn(rows("DOCUMENTS_READY"));
        service.complete(1L,"INVENTORY_RESERVED",new PiWorkflowRequest(null));
        verify(business).reserveAfterPayment(pi,new BigDecimal("100"));verify(mapper,never()).complete(eq(1L),eq(9),any(),any(),any());
    }
    @Test void revisionInheritsPurchaseContractButNeverOldReceipt() {
        pi.setPreviousRevisionId(2L);
        var previous = new PiView(); previous.setId(2L);
        when(pis.selectById(2L)).thenReturn(previous);
        when(mapper.selectSteps(1L)).thenReturn(List.of(new PiWorkflowStepRecord(10,"PURCHASE_CONTRACT_READY","合同","PENDING",null,null,null,null)));
        when(mapper.selectSteps(2L)).thenReturn(rows("DOCUMENTS_READY","PURCHASE_CONTRACT_READY","CUSTOMER_RECEIVED"));
        when(business.allDispatched(1L)).thenReturn(true);when(business.allTracked(1L)).thenReturn(true);
        var view = service.get(1L);
        assertThat(view.steps().stream().filter(s->s.code().equals("PURCHASE_CONTRACT_READY")).findFirst().orElseThrow().status()).isEqualTo("COMPLETED");
        assertThat(view.steps().stream().filter(s->s.code().equals("CUSTOMER_RECEIVED")).findFirst().orElseThrow().status()).isEqualTo("PENDING");
        assertThat(view.currentStep()).isEqualTo("DOCUMENTS_READY");
    }
    @Test void agentCannotCompleteInternalSteps() {
        var agent = new UserAuthRecord(2L,"agent","unused","WEB_AGENT",3L,null,true);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(agent,null,List.of(new SimpleGrantedAuthority("ROLE_WEB_AGENT"),new SimpleGrantedAuthority("PI_WRITE"))));
        assertThatThrownBy(()->service.complete(1L,"DOCUMENTS_READY",new PiWorkflowRequest("x"))).isInstanceOf(BusinessException.class);
        verify(mapper,never()).complete(anyLong(),anyInt(),any(),any(),any());
    }
    @Test void productionUpdateRemainsOptionalAndAudited() {
        when(mapper.insertUpdate(anyLong(),any(),any(),any(),any())).thenReturn(1);
        service.recordProductionUpdate(1L,new PiWorkflowRequest("跟进",null,null,null,null,"正在生产",null,"材料齐套",null,null,null,null,null,null,null,false));
        verify(mapper).insertUpdate(eq(1L),eq("PRODUCTION_FOLLOW_UP"),any(),eq("跟进"),any());
    }
    private void paid(){pi.setPaidAmount(new BigDecimal("100"));when(business.hasReservedStock(pi)).thenReturn(true);}
    private List<PiWorkflowStepRecord> rows(String... codes){return Arrays.stream(codes).map(c->row(c,c.equals("DOCUMENTS_READY")?jsonDocuments():c.equals("PURCHASE_CONTRACT_READY")?"{\"purchaseContractParty\":\"SAVA\",\"purchaseContractNo\":\"BUY-1\"}":c.equals("FORWARDER_SELECTED")?forwarderJson("CUSTOMER"):"{}")).toList();}
    private String forwarderJson(String responsibility) {
        return """
            {"forwarderResponsibility":"%s","forwarderName":"物流公司","forwarderAddress":"物流园仓库","forwarderContact":"收货联系人"}
            """.formatted(responsibility);
    }
    private String jsonDocuments() {
        return """
            {"contractNo":"SALE-1","contractReady":true,"paymentTableReady":true}
            """;
    }
    @Test void historicalCompletionWithoutContractEvidenceCanBeCorrected() {
        when(mapper.selectStepsForUpdate(1L)).thenReturn(List.of(row("DOCUMENTS_READY","{}")));
        service.complete(1L,"DOCUMENTS_READY",new PiWorkflowRequest("补录","SALE-NEW",true,true,false,null,null,null,null,null,null,null,null,null,null,null));
        verify(mapper).complete(eq(1L),eq(3),any(),eq("补录"),contains("SALE-NEW"));
    }
    @ParameterizedTest
    @CsvSource({"MANUAL,DOMESTIC,true","MANUAL,EXPORT,false","MANUAL,EXPORT,true",
            "CONFIGURED,DOMESTIC,true","CONFIGURED,EXPORT,false","CONFIGURED,EXPORT,true",
            "LEGACY,DOMESTIC,true","LEGACY,EXPORT,false","LEGACY,EXPORT,true"})
    void unshippedPiCannotCompleteDispatchOrSkipToLaterStepsEvenWithStoredCompletion(
            String mode,String tradeType,boolean domesticShipment) throws Exception {
        configureDispatchScenario(mode,tradeType,domesticShipment);
        var stored=rows(Arrays.stream(PiWorkflowStepCode.values()).map(Enum::name).toArray(String[]::new));
        when(mapper.selectSteps(1L)).thenReturn(stored);
        when(mapper.selectStepsForUpdate(1L)).thenReturn(stored);
        pi.setTotalAmount(new BigDecimal("100"));paid();
        var guardedCodes=Set.of("STOCK_DISPATCHED","DOMESTIC_EXPRESS_BOOKED","WAREHOUSE_ARRIVED",
                "TRACKING_RECORDED","CUSTOMER_RECEIVED","CI_SENT","RD_SENT","RD_SIGNED",
                "PAYMENT_SETTLED","CMR_COLLECTED","CASE_CLOSED");
        var view=service.get(1L);
        if("CONFIGURED".equals(mode)) {
            assertThat(view.totalCount()).isEqualTo(19);
            assertThat(view.steps().get(8).code()).isEqualTo("STOCK_DISPATCHED");
        }
        for(var step:view.steps()) {
            if(!guardedCodes.contains(step.code()))continue;
            assertThat(step.status()).as("%s must reflect actual stock",step.code()).isEqualTo("PENDING");
            assertThatThrownBy(()->service.complete(1L,step.code(),new PiWorkflowRequest("尝试跳步")))
                    .as("%s must reject direct completion",step.code())
                    .isInstanceOfSatisfying(BusinessException.class,error->assertThat(error.getCode()).isEqualTo("PI_WORKFLOW_DISPATCH_REQUIRED"));
        }
        verify(mapper,never()).complete(anyLong(),anyInt(),any(),any(),any());
    }
    @ParameterizedTest
    @CsvSource({"MANUAL,DOMESTIC,true","MANUAL,EXPORT,false","CONFIGURED,DOMESTIC,true",
            "CONFIGURED,EXPORT,false","LEGACY,DOMESTIC,true","LEGACY,EXPORT,true"})
    void dispatchStepFollowsActualStockAndReturnsToPendingAfterReversal(
            String mode,String tradeType,boolean domesticShipment) throws Exception {
        configureDispatchScenario(mode,tradeType,domesticShipment);
        when(business.allDispatched(1L)).thenReturn(true);
        var view=service.get(1L);
        assertThat(view.steps().stream().filter(s->s.code().equals("STOCK_DISPATCHED")).findFirst().orElseThrow().status()).isEqualTo("COMPLETED");
        when(mapper.selectSteps(1L)).thenReturn(rows("STOCK_DISPATCHED","CASE_CLOSED"));
        when(business.allDispatched(1L)).thenReturn(false);
        assertThat(service.get(1L).steps().stream().filter(s->Set.of("STOCK_DISPATCHED","CASE_CLOSED").contains(s.code())))
                .allSatisfy(step->assertThat(step.status()).isEqualTo("PENDING"));
    }
    @Test void completionFilterRechecksAllManualStepsAndActualDispatch() throws Exception {
        configureDispatchScenario("MANUAL","EXPORT",false);
        when(pis.selectOrderCompletionCandidates(null,"SO-QA")).thenReturn(List.of(pi));
        when(business.allDispatched(1L)).thenReturn(true);
        when(mapper.selectSteps(1L)).thenReturn(rows("CASE_CLOSED"));
        assertThat(service.listCompletedOrderPiIds(null,"SO-QA")).isEmpty();
        when(mapper.selectSteps(1L)).thenReturn(rows("DOCUMENTS_READY","GOODS_PREPARED","FORWARDER_SELECTED",
                "PAYMENT_SETTLED","CASE_CLOSED"));
        assertThat(service.get(1L).completedCount()).isEqualTo(7);
        assertThat(service.listCompletedOrderPiIds(null,"SO-QA")).containsExactly(1L);
        when(business.allDispatched(1L)).thenReturn(false);
        assertThat(service.listCompletedOrderPiIds(null,"SO-QA")).isEmpty();
    }

    @Test void manualPreparationsRemainAvailableBeforeDispatch() throws Exception {
        configureDispatchScenario("MANUAL","EXPORT",false);
        for(var code:List.of("DOCUMENTS_READY","GOODS_PREPARED","FORWARDER_SELECTED")) {
            service.complete(1L,code,new PiWorkflowRequest("出库前准备"));
            verify(mapper).complete(eq(1L),eq(PiWorkflowStepCode.parse(code).order()),any(),any(),any());
        }
    }
    private void configureDispatchScenario(String mode,String tradeType,boolean domesticShipment) throws Exception {
        pi.setTradeType(tradeType);pi.setStatus("RELEASED");
        var node=json.createObjectNode();
        var terms=node.putObject("business").put("warehouseId",2).put("domesticShipment",domesticShipment);
        if("MANUAL".equals(mode))terms.put("workflowMode","USER_CONFIRMED");
        when(business.document(1L)).thenReturn(json.treeToValue(node,PiDocumentSnapshot.class));
        if("CONFIGURED".equals(mode)) {
            var profiles=mock(PiFulfillmentProfileService.class);
            ReflectionTestUtils.setField(service,"profiles",profiles);
            var rules=new PiFulfillmentRules("PREPAY","SELLER_TRANSPORT",true,true,true,true,true,true,
                    List.of("CI","RD","CMR"),List.of(2L));
            when(profiles.resolveProfile(any())).thenReturn(new PiFulfillmentProfile(9L,"STANDARD","1","完整履约",
                    tradeType,"Seller","EU","1",rules,true,null));
        }
    }
    private PiWorkflowStepRecord row(String code,String detail){var step=PiWorkflowStepCode.parse(code);return new PiWorkflowStepRecord(step.order(),code,step.stepName(),"COMPLETED",1L,null,null,detail);}
}
