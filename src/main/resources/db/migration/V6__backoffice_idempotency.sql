-- Backoffice repeats a request after a lost answer; the key keeps one message and one file per request.
ALTER TABLE ticket.ticket_messages ADD COLUMN idempotency_key VARCHAR(100);
CREATE UNIQUE INDEX uq_ticket_messages_idempotency ON ticket.ticket_messages (author_id, idempotency_key) WHERE idempotency_key IS NOT NULL;
ALTER TABLE ticket.ticket_attachments ADD COLUMN idempotency_key VARCHAR(100);
CREATE UNIQUE INDEX uq_ticket_attachments_idempotency ON ticket.ticket_attachments (message_id, idempotency_key) WHERE idempotency_key IS NOT NULL;
-- Employees see tickets of every group, most recently changed first.
CREATE INDEX ix_tickets_updated ON ticket.tickets (updated_at DESC, id DESC);
