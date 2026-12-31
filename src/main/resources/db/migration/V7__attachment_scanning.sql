-- A file is given out only after the antivirus has passed it. Files uploaded earlier are checked as well.
ALTER TABLE ticket.ticket_attachments
    ADD COLUMN scan_state VARCHAR(16) NOT NULL DEFAULT 'PENDING' CHECK (scan_state IN ('PENDING','CLEAN','INFECTED')),
    -- Name of what was found; never shown to customers.
    ADD COLUMN scan_finding VARCHAR(255),
    ADD COLUMN scan_attempts INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN scan_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    ADD CONSTRAINT ck_ticket_attachments_finding CHECK ((scan_state = 'INFECTED') = (scan_finding IS NOT NULL));
CREATE INDEX ix_ticket_attachments_scan ON ticket.ticket_attachments (created_at DESC, id DESC) WHERE scan_state = 'PENDING';
