# API тікетів

Усі приклади потребують Bearer JWT описаного в README контракту. Для manager/admin запитів потрібні відповідні scopes. Відповідь списку: `{content, page, size, totalElements, totalPages, last}`. Помилки повертають `{code, message}` і, за потреби, `fields` з помилками валідації; тікет іншої компанії повертає 404.

Клієнтські маршрути працюють із листуванням компанії з токена: читання потребує `MESSAGES_READ`, створення, відповіді, вкладення й закриття — `MESSAGES_SEND` (перевіряє Access на кожен запит). Без дозволу — 403 `MESSAGES_PERMISSION_DENIED`, без корпоративного контексту в токені — 403 `CORPORATE_CONTEXT_REQUIRED`, Access недоступний — 503 `ACCESS_UNAVAILABLE`.

## Клієнт

Створити кредитне звернення:

```http
POST /api/client/v1/tickets
Authorization: Bearer <client-token>
Content-Type: application/json

{
  "type": "CREDIT",
  "topic": "LOANS",
  "title": "Умови кредитування",
  "content": "Потрібна консультація щодо кредиту на обладнання",
  "priority": "NORMAL"
}
```

Відповідь 201 містить `id` тікета, `assignedGroupId`, `status: NEW` та метадані. Перший текст уже збережений у треді. `priority` необов'язковий, типово `NORMAL`; також доступні `LOW`, `HIGH`, `URGENT`.

Отримати повідомлення: `GET /api/client/v1/tickets/{ticketId}/thread?page=0&size=50`.

```http
POST /api/client/v1/tickets/{ticketId}/reply
Authorization: Bearer <client-token>
Content-Type: application/json

{"content":"Цікавить строк до 24 місяців","parentMessageId":"<visible-message-uuid>"}
```

`parentMessageId` необов'язковий. Вказане повідомлення має належати цьому тікету й бути публічним. Текст — від 1 до 5000 символів; заголовок — до 255.

```http
PUT /api/client/v1/tickets/{ticketId}/close
Authorization: Bearer <client-token>
Content-Type: application/json

{"rating":5,"feedback":"Дякую за консультацію"}
```

Обидва поля необов'язкові, оцінка 1–5, відгук до 2000 символів. Закриття остаточне.

## Менеджер

1. `GET /api/bank/v1/tickets/queue` — черга його групи.
2. `POST /api/bank/v1/tickets/{ticketId}/claim` — призначити собі, тіло не потрібне. Програш у конкурентному призначенні повертає 409.
3. `PUT /api/bank/v1/tickets/{ticketId}/read` — зафіксувати початок опрацювання.
4. `POST /api/bank/v1/tickets/{ticketId}/reply` — `{ "content": "...", "parentMessageId": "..." }`.
5. `PUT /api/bank/v1/tickets/{ticketId}/resolve` — `{ "comment": "Надано умови кредитування" }`. Коментар потрапляє у тред, статус — `RESOLVED`.

Передати: `PUT /{ticketId}/reassign` з `{ "toManagerId": "<manager-user-uuid>" }`. Відхилити: `PUT /{ticketId}/reject` з `{ "comment": "Дублікат звернення" }`. Нотатка: `POST /{ticketId}/notes` з `{ "content": "Внутрішня перевірка" }`. Для цих дій потрібне поточне призначення.

## Налаштування груп

```http
POST /api/bank/v1/ticket-admin/groups
Authorization: Bearer <admin-token>
Content-Type: application/json

{
  "code":"MORTGAGE_SUPPORT",
  "name":"Іпотечне кредитування",
  "description":"Команда іпотеки",
  "active":true,
  "maxQueueSize":1000,
  "slaResponseMinutes":120,
  "slaResolutionMinutes":1440
}
```

`maxQueueSize` необов'язковий; SLA-поля обов'язкові й додатні. Після отримання `id` створити тему:

```http
POST /api/bank/v1/ticket-admin/topics
Authorization: Bearer <admin-token>
Content-Type: application/json

{
  "code":"MORTGAGE",
  "nameUk":"Іпотека",
  "nameEn":"Mortgage",
  "defaultGroupId":"<group-uuid>",
  "active":true
}
```

Синхронізувати менеджера; `managerId` має відповідати `sub` його токена:

```http
PUT /api/bank/v1/ticket-admin/managers/{managerId}
Authorization: Bearer <admin-token>
Content-Type: application/json

{
  "groupId":"<group-uuid>",
  "name":"Менеджер іпотеки",
  "email":"manager@bank.example",
  "active":true,
  "onVacation":false,
  "maxConcurrentTickets":20
}
```

Спеціальна маршрутизація для конкретного типу:

```http
PUT /api/bank/v1/ticket-admin/routings
Authorization: Bearer <admin-token>
Content-Type: application/json

{"type":"CREDIT","topic":"MORTGAGE","groupId":"<group-uuid>","active":true}
```

Обмеження `maxConcurrentTickets` необов'язкове. Вимкнене спеціальне правило блокує комбінацію, а не повертає її на маршрут теми.

## Файли

Upload — `multipart/form-data`, поле `file`, шлях `/{ticketId}/messages/{messageId}/attachments`. Файл можна додати тільки до свого повідомлення в активному тікеті своєї компанії. Download — `/{ticketId}/attachments/{attachmentId}`. Ті ж шляхи є в клієнтському й банківському каналах із відповідними перевірками доступу. Клієнт не може завантажити файл внутрішньої нотатки навіть за відомим UUID. Поле `status` вкладення: `AVAILABLE`, `CHECKING` (триває антивірусна перевірка, download — 409 `ATTACHMENT_BEING_CHECKED`), `BLOCKED` (409 `ATTACHMENT_BLOCKED`).
