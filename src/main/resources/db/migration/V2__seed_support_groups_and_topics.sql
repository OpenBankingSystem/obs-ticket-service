INSERT INTO ticket.ticket_groups (code, name, description) VALUES
    ('SIGN_SUPPORT_GROUP', 'Підписання документів та довідки', 'Довідки від банку та підписання документів'),
    ('PAYMENTS_SUPPORT_GROUP', 'Платежі та валютні операції', 'Платежі, картки та валютні операції'),
    ('FIN_MONITORING_GROUP', 'Фінансовий моніторинг', 'Питання фінансового моніторингу'),
    ('GENERAL_SUPPORT_GROUP', 'Загальна підтримка', 'Надсилання документів та інші питання'),
    ('CLIENT_SUPPORT', 'Підтримка клієнтів', 'Підтримка клієнтів та питання користувачів'),
    ('LOANS_SUPPORT_GROUP', 'Кредити', 'Кредитні заявки та питання кредитування'),
    ('DEPOSITS_SUPPORT_GROUP', 'Депозити', 'Депозитні продукти'),
    ('TECH_SUPPORT_GROUP', 'Технічна підтримка', 'Технічні питання, безпека та акаунти');

INSERT INTO ticket.ticket_topics (code, name_uk, name_en, default_group_id)
SELECT topic.code, topic.name_uk, topic.name_en, ticket_group.id
FROM (VALUES
    ('BANK_CERTIFICATE', 'Довідка від банку', 'Bank certificate', 'SIGN_SUPPORT_GROUP'),
    ('SIGN_DOCUMENT', 'Підписання документів', 'Document signing', 'SIGN_SUPPORT_GROUP'),
    ('CURRENCY_TRANSACTIONS', 'Валютні операції', 'Currency transactions', 'PAYMENTS_SUPPORT_GROUP'),
    ('FIN_MONITORING', 'Фінмоніторинг', 'Financial monitoring', 'FIN_MONITORING_GROUP'),
    ('DOCUMENT_SEND', 'Надсилання документів', 'Document send', 'GENERAL_SUPPORT_GROUP'),
    ('SUPPORT', 'Підтримка', 'Support', 'CLIENT_SUPPORT'),
    ('USERS', 'Користувачі', 'Users', 'CLIENT_SUPPORT'),
    ('LOANS', 'Кредити', 'Loans', 'LOANS_SUPPORT_GROUP'),
    ('DEPOSITS', 'Депозити', 'Deposits', 'DEPOSITS_SUPPORT_GROUP'),
    ('PAYMENTS', 'Платежі', 'Payments', 'PAYMENTS_SUPPORT_GROUP'),
    ('CARDS', 'Карти', 'Cards', 'PAYMENTS_SUPPORT_GROUP'),
    ('TECHNICAL', 'Технічні', 'Technical', 'TECH_SUPPORT_GROUP'),
    ('SECURITY', 'Безпека', 'Security', 'TECH_SUPPORT_GROUP'),
    ('ACCOUNT', 'Акаунт', 'Account', 'TECH_SUPPORT_GROUP'),
    ('OTHER', 'Інше', 'Other', 'GENERAL_SUPPORT_GROUP')
) AS topic(code, name_uk, name_en, group_code)
JOIN ticket.ticket_groups ticket_group ON ticket_group.code = topic.group_code;
