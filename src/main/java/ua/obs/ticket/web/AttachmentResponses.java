package ua.obs.ticket.web;

import java.nio.charset.StandardCharsets;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import ua.obs.ticket.application.AttachmentDownload;

final class AttachmentResponses {
    private AttachmentResponses() {
    }

    static ResponseEntity<byte[]> download(AttachmentDownload attachment) {
        String filename = attachment.fileName() == null ? "attachment" : attachment.fileName()
                .replaceAll("[\\r\\n\\x00]", "_").replace('\\', '_').replace('/', '_');
        if (filename.isBlank()) {
            filename = "attachment";
        }
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(filename, StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .cacheControl(CacheControl.noStore())
                .contentLength(attachment.content().length)
                .body(attachment.content());
    }
}
