package com.phoneuse.shizuku;

interface IAccessibilityRepairService {
    void destroy() = 16777114;
    String repair(String serviceComponent) = 1;
    String startMonitoring(String serviceComponent) = 2;
    String recoverOnce(String serviceComponent) = 6;
    String captureFailureEvidence(String serviceComponent) = 7;
    void stopMonitoring() = 3;
    String executeShellCommand(String command) = 4;
    String accessibilityMonitorDiagnostics() = 5;
}
