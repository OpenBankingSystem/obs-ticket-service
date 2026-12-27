CREATE TABLE ticket.event_outbox (
    event_id uuid PRIMARY KEY DEFAULT uuidv7(),
    ticket_id uuid NOT NULL REFERENCES ticket.tickets(id) ON DELETE CASCADE,
    event_type varchar(128) NOT NULL,
    resource_version bigint NOT NULL CHECK (resource_version >= 0),
    assigned_group_id uuid NOT NULL,
    assigned_manager_id uuid,
    occurred_at timestamptz NOT NULL,
    envelope bytea NOT NULL,
    attempts integer NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    next_attempt_at timestamptz NOT NULL DEFAULT now(),
    last_error varchar(128),
    sent_at timestamptz
);

CREATE INDEX idx_ticket_event_outbox_due ON ticket.event_outbox (next_attempt_at, occurred_at, event_id)
    WHERE sent_at IS NULL;
CREATE INDEX idx_ticket_event_outbox_order ON ticket.event_outbox (ticket_id, resource_version, event_id)
    WHERE sent_at IS NULL;
