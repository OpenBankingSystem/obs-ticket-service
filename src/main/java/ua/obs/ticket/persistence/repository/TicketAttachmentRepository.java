package ua.obs.ticket.persistence.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import ua.obs.ticket.persistence.entity.TicketAttachment;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TicketAttachmentRepository extends JpaRepository<TicketAttachment, UUID> {
    Optional<TicketAttachment> findByIdAndTicketId(UUID id, UUID ticketId);

    List<TicketAttachment> findByMessageId(UUID messageId);

    @Query("""
            select a.id as id, a.ticketId as ticketId, a.messageId as messageId,
                   a.uploaderId as uploaderId, a.fileName as fileName, a.contentType as contentType,
                   a.sizeBytes as sizeBytes, a.createdAt as createdAt, a.scanState as scanState
              from TicketAttachment a where a.messageId = :messageId order by a.createdAt, a.id
            """)
    List<AttachmentMetadata> findMetadataByMessageId(UUID messageId);

    @Query("""
            select a.id as id, a.ticketId as ticketId, a.messageId as messageId,
                   a.uploaderId as uploaderId, a.fileName as fileName, a.contentType as contentType,
                   a.sizeBytes as sizeBytes, a.createdAt as createdAt, a.scanState as scanState
              from TicketAttachment a where a.messageId in :messageIds order by a.createdAt, a.id
            """)
    List<AttachmentMetadata> findMetadataByMessageIds(Collection<UUID> messageIds);

    Optional<TicketAttachment> findByMessageIdAndIdempotencyKey(UUID messageId, String idempotencyKey);

    long countByMessageId(UUID messageId);
}
