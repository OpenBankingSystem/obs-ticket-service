-- Correspondence with the bank belongs to the company: members holding MESSAGES_READ see it, MESSAGES_SEND writes.
-- user_id stays the author. Tickets created before this migration have no company and stay visible to their author only.
ALTER TABLE ticket.tickets ADD COLUMN client_id UUID;
CREATE INDEX ix_tickets_client_created ON ticket.tickets (client_id, created_at DESC) WHERE client_id IS NOT NULL;
