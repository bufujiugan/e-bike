package com.bike.server.pi;

public interface PiWorkflowService {
    PiWorkflowView get(long piId);
    CustomerProgress summarizeCustomerProgress(PiView publishedPi);
    record CustomerProgress(int totalCount, String currentStep, java.util.List<String> completedSteps) {}
    PiWorkflowView complete(long piId, String stepCode, PiWorkflowRequest request);
    PiWorkflowView recordProductionUpdate(long piId, PiWorkflowRequest request);
}
