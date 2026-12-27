CREATE SCHEMA IF NOT EXISTS ticket;

CREATE TABLE ticket.ticket_groups (
    id UUID PRIMARY KEY DEFAULT uuidv7(),
    code VARCHAR(100) NOT NULL UNIQUE,
    name VARCHAR(255) NOT NULL,
    description VARCHAR(1000),
    active BOOLEAN NOT NULL DEFAULT TRUE,
    max_queue_size INTEGER,
    sla_response_minutes INTEGER NOT NULL DEFAULT 120,
    sla_resolution_minutes INTEGER NOT NULL DEFAULT 1440,
    CONSTRAINT ck_ticket_groups_code CHECK (length(btrim(code)) > 0),
    CONSTRAINT ck_ticket_groups_name CHECK (length(btrim(name)) > 0),
    CONSTRAINT ck_ticket_groups_queue_size CHECK (max_queue_size IS NULL OR max_queue_size > 0),
    CONSTRAINT ck_ticket_groups_response_sla CHECK (sla_response_minutes > 0),
    CONSTRAINT ck_ticket_groups_resolution_sla CHECK (sla_resolution_minutes > 0)
);

CREATE TABLE ticket.ticket_topics (
    id UUID PRIMARY KEY DEFAULT uuidv7(),
    code VARCHAR(100) NOT NULL UNIQUE,
    name_uk VARCHAR(255) NOT NULL,
    name_en VARCHAR(255) NOT NULL,
    default_group_id UUID NOT NULL REFERENCES ticket.ticket_groups(id),
    active BOOLEAN NOT NULL DEFAULT TRUE,
    CONSTRAINT ck_ticket_topics_code CHECK (length(btrim(code)) > 0),
    CONSTRAINT ck_ticket_topics_name_uk CHECK (length(btrim(name_uk)) > 0),
    CONSTRAINT ck_ticket_topics_name_en CHECK (length(btrim(name_en)) > 0)
);

CREATE TABLE ticket.ticket_routings (
    id UUID PRIMARY KEY DEFAULT uuidv7(),
    message_type VARCHAR(50) NOT NULL,
    topic_code VARCHAR(100) NOT NULL REFERENCES ticket.ticket_topics(code),
    group_id UUID NOT NULL REFERENCES ticket.ticket_groups(id),
    active BOOLEAN NOT NULL DEFAULT TRUE,
    CONSTRAINT uq_ticket_routings_type_topic UNIQUE (message_type, topic_code),
    CONSTRAINT ck_ticket_routings_message_type CHECK (message_type IN (
        'SIGN_BANK_CEP_STATEMENT', 'SIGN_DOCUMENT', 'PROVIDE_DOCUMENTS', 'CONFIRM',
        'QUESTION', 'CREDIT', 'DEPOSITS', 'USERS', 'PAYMENTS', 'EMERGENCY', 'GENERAL'
    ))
);

CREATE TABLE ticket.managers (
    id UUID PRIMARY KEY,
    group_id UUID NOT NULL REFERENCES ticket.ticket_groups(id),
    name VARCHAR(255) NOT NULL,
    email VARCHAR(255) NOT NULL,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    on_vacation BOOLEAN NOT NULL DEFAULT FALSE,
    max_concurrent_tickets INTEGER,
    CONSTRAINT ck_managers_name CHECK (length(btrim(name)) > 0),
    CONSTRAINT ck_managers_email CHECK (length(btrim(email)) > 0),
    CONSTRAINT ck_managers_concurrent_tickets CHECK (max_concurrent_tickets IS NULL OR max_concurrent_tickets > 0)
);

CREATE TABLE ticket.tickets (
    id UUID PRIMARY KEY DEFAULT uuidv7(),
    user_id UUID NOT NULL,
    message_type VARCHAR(50) NOT NULL,
    topic_code VARCHAR(100) NOT NULL REFERENCES ticket.ticket_topics(code),
    title VARCHAR(255) NOT NULL,
    priority VARCHAR(20) NOT NULL DEFAULT 'NORMAL',
    status VARCHAR(20) NOT NULL DEFAULT 'NEW',
    assigned_group_id UUID NOT NULL REFERENCES ticket.ticket_groups(id),
    assigned_manager_id UUID REFERENCES ticket.managers(id),
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    assigned_at TIMESTAMPTZ,
    read_at TIMESTAMPTZ,
    resolved_at TIMESTAMPTZ,
    closed_at TIMESTAMPTZ,
    resolution_comment VARCHAR(5000),
    satisfaction_rating INTEGER,
    user_feedback VARCHAR(2000),
    reassign_count INTEGER NOT NULL DEFAULT 0,
    response_time_minutes INTEGER,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT ck_tickets_message_type CHECK (message_type IN (
        'SIGN_BANK_CEP_STATEMENT', 'SIGN_DOCUMENT', 'PROVIDE_DOCUMENTS', 'CONFIRM',
        'QUESTION', 'CREDIT', 'DEPOSITS', 'USERS', 'PAYMENTS', 'EMERGENCY', 'GENERAL'
    )),
    CONSTRAINT ck_tickets_title CHECK (length(btrim(title)) > 0),
    CONSTRAINT ck_tickets_priority CHECK (priority IN ('LOW', 'NORMAL', 'HIGH', 'URGENT')),
    CONSTRAINT ck_tickets_status CHECK (status IN ('NEW', 'ASSIGNED', 'IN_PROGRESS', 'RESOLVED', 'CLOSED', 'REJECTED')),
    CONSTRAINT ck_tickets_satisfaction_rating CHECK (satisfaction_rating IS NULL OR satisfaction_rating BETWEEN 1 AND 5),
    CONSTRAINT ck_tickets_reassign_count CHECK (reassign_count >= 0),
    CONSTRAINT ck_tickets_response_time CHECK (response_time_minutes IS NULL OR response_time_minutes >= 0),
    CONSTRAINT ck_tickets_version CHECK (version >= 0)
);

CREATE TABLE ticket.ticket_messages (
    id UUID PRIMARY KEY DEFAULT uuidv7(),
    ticket_id UUID NOT NULL REFERENCES ticket.tickets(id),
    parent_message_id UUID,
    author_id UUID NOT NULL,
    author_type VARCHAR(20) NOT NULL,
    content VARCHAR(5000) NOT NULL,
    internal_note BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_ticket_messages_id_ticket UNIQUE (id, ticket_id),
    CONSTRAINT fk_ticket_messages_parent FOREIGN KEY (parent_message_id, ticket_id)
        REFERENCES ticket.ticket_messages(id, ticket_id),
    CONSTRAINT ck_ticket_messages_author_type CHECK (author_type IN ('USER', 'MANAGER')),
    CONSTRAINT ck_ticket_messages_content CHECK (length(btrim(content)) > 0),
    CONSTRAINT ck_ticket_messages_internal_note CHECK (NOT internal_note OR author_type = 'MANAGER'),
    CONSTRAINT ck_ticket_messages_parent CHECK (parent_message_id IS NULL OR parent_message_id <> id)
);

CREATE TABLE ticket.ticket_attachments (
    id UUID PRIMARY KEY DEFAULT uuidv7(),
    ticket_id UUID NOT NULL REFERENCES ticket.tickets(id),
    message_id UUID NOT NULL,
    uploader_id UUID NOT NULL,
    file_name VARCHAR(255) NOT NULL,
    content_type VARCHAR(100) NOT NULL,
    size_bytes BIGINT NOT NULL,
    content BYTEA NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_ticket_attachments_message FOREIGN KEY (message_id, ticket_id)
        REFERENCES ticket.ticket_messages(id, ticket_id),
    CONSTRAINT ck_ticket_attachments_file_name CHECK (length(btrim(file_name)) > 0),
    CONSTRAINT ck_ticket_attachments_content_type CHECK (length(btrim(content_type)) > 0),
    CONSTRAINT ck_ticket_attachments_size CHECK (size_bytes > 0 AND size_bytes <= 10485760),
    CONSTRAINT ck_ticket_attachments_content_size CHECK (octet_length(content) = size_bytes)
);

CREATE INDEX ix_ticket_topics_default_group ON ticket.ticket_topics(default_group_id);
CREATE INDEX ix_ticket_routings_group ON ticket.ticket_routings(group_id);
CREATE INDEX ix_ticket_routings_topic ON ticket.ticket_routings(topic_code);
CREATE INDEX ix_managers_group_active ON ticket.managers(group_id, active, on_vacation);
CREATE INDEX ix_tickets_user_created ON ticket.tickets(user_id, created_at DESC, id DESC);
CREATE INDEX ix_tickets_group_queue ON ticket.tickets(assigned_group_id, status, created_at, id);
CREATE INDEX ix_tickets_manager_queue ON ticket.tickets(assigned_manager_id, status, created_at, id);
CREATE INDEX ix_tickets_topic ON ticket.tickets(topic_code);
CREATE INDEX ix_ticket_messages_thread ON ticket.ticket_messages(ticket_id, created_at, id);
CREATE INDEX ix_ticket_messages_public_thread ON ticket.ticket_messages(ticket_id, created_at, id) WHERE NOT internal_note;
CREATE INDEX ix_ticket_messages_parent ON ticket.ticket_messages(parent_message_id, ticket_id) WHERE parent_message_id IS NOT NULL;
CREATE INDEX ix_ticket_attachments_message ON ticket.ticket_attachments(message_id);
CREATE INDEX ix_ticket_attachments_ticket ON ticket.ticket_attachments(ticket_id);
