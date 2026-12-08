package com.bike.server.pi;

public interface PiWorkflowService {
    java.util.List<Long> completedPiIds(java.util.List<PiView> candidates);
    java.util.List<Long> listCompletedOrderPiIds(Long agentId, String orderKeyword);
    PiWorkflowView get(long piId);
    CustomerProgress summarizeCustomerProgress(PiView publishedPi);
    record CustomerProgress(int totalCount, String currentStep, java.util.List<String> completedSteps) {}
    PiWorkflowView complete(long piId, String stepCode, PiWorkflowRequest request);
    PiWorkflowView recordProductionUpdate(long piId, PiWorkflowRequest request);
}
