package ua.obs.ticket.application;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "ticket.scanner.job", havingValue = "true", matchIfMissing = true)
class AttachmentScanJob {
    private final AttachmentScanning scanning;
    AttachmentScanJob(AttachmentScanning scanning) { this.scanning = scanning; }
    @Scheduled(fixedDelayString = "${ticket.scanner.interval:500ms}")
    void run() { for (int i = 0; i < 20 && scanning.scanNext(); i++) { } }
}
