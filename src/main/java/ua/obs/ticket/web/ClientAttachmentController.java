package ua.obs.ticket.web;

import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import ua.obs.ticket.application.AttachmentService;
import ua.obs.ticket.application.AttachmentView;
import ua.obs.ticket.application.MessagePermissions;

@RestController
@RequestMapping("/api/client/v1/tickets/{ticketId}")
public class ClientAttachmentController {
    private final AttachmentService attachments;
    private final MessagePermissions permissions;

    public ClientAttachmentController(AttachmentService attachments, MessagePermissions permissions) {
        this.attachments = attachments;
        this.permissions = permissions;
    }

    @PostMapping(value = "/messages/{messageId}/attachments", consumes = MediaType.MULTIPART_FORM_DATA_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public AttachmentView upload(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID ticketId,
                                 @PathVariable UUID messageId, @RequestPart("file") MultipartFile file) {
        return attachments.uploadClient(ticketId, messageId, permissions.sender(jwt), file);
    }

    @GetMapping(value = "/messages/{messageId}/attachments", produces = MediaType.APPLICATION_JSON_VALUE)
    public List<AttachmentView> list(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID ticketId,
                                    @PathVariable UUID messageId) {
        return attachments.listClient(ticketId, messageId, permissions.reader(jwt));
    }

    @GetMapping(value = "/attachments/{attachmentId}", produces = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    public ResponseEntity<byte[]> download(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID ticketId,
                                           @PathVariable UUID attachmentId) {
        return AttachmentResponses.download(attachments.downloadClient(ticketId, attachmentId, permissions.reader(jwt)));
    }
}
