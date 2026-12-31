# OBS Ticket Service

Спілкування клієнта з менеджером банку через тікети. Перенесено прикладну логіку з `communication-service`: тема звернення визначає групу менеджерів, тікет потрапляє в її чергу, менеджер бере його в роботу й веде переписку з клієнтом. Групи, теми та спеціальні правила маршрутизації налаштовуються через API.

Java 25, Spring Boot 4.0.11, Spring Data JPA, PostgreSQL 18, Flyway, OAuth2 Resource Server. Один виконуваний JAR; власна схема `ticket`, без доступу до таблиць інших сервісів. UUIDv7 створює PostgreSQL. Технічний час — UTC.

## Правила тікетів

- Клієнт створює звернення з типом, темою, заголовком і першим повідомленням. Власник береться з перевіреного токена.
- Активне правило `type + topic` визначає групу. Якщо правила немає, використовується група теми. Явно вимкнене правило забороняє цю комбінацію. Вимкнена тема або група не приймає нові звернення.
- Менеджер бачить чергу та треди своєї актуальної групи. Змінювати тікет, відповідати, додавати нотатки, вирішувати та відхиляти може тільки призначений менеджер.
- Передавання тікета можливе активному менеджеру тієї ж групи, який не у відпустці й має вільний ліміт. Відпустка не забирає доступ до вже призначених тікетів.
- Ліміти активних тікетів групи та менеджера перевіряються під блокуванням рядка. Два менеджери не можуть одночасно взяти один тікет.
- Звернення належать компанії клієнта: людина з `MESSAGES_READ` бачить усе листування своєї компанії, з `MESSAGES_SEND` — створює, відповідає, додає файли й закриває звернення з оцінкою 1–5. Автор зберігається в `userId`. Тікети без компанії, створені до 2026-10-12, бачить лише їхній автор. Внутрішні нотатки, їхні вкладення та посилання на них для клієнта недоступні.
- Вкладення до свого повідомлення: до 10 файлів, кожен до 10 MiB. Байти й метадані зберігаються атомарно у БД; список вкладень читає лише метадані. Завантаження файла оновлює час і версію тікета. Файли видаються як `attachment`, `application/octet-stream`, `nosniff`, `no-store`.
- Кожен файл спершу перевіряє ClamAV. Поки перевірка триває (`status: CHECKING`) або знайдено вірус (`BLOCKED`), файл не віддається нікому: 409 `ATTACHMENT_BEING_CHECKED` чи `ATTACHMENT_BLOCKED`. Коли антивірус недоступний, файли чекають. Після оновлення так само перевіряються всі раніше завантажені файли, тож до завершення перевірки вони недоступні. Знахідка потрапляє в аудит як `TICKET_ATTACHMENT_BLOCKED`.
- `TICKET_SCANNER_ADDRESS` (`127.0.0.1:3310`) обов'язкова поза профілями `dev`, `test`, `local`. Протокол clamd не шифрується, тому дозволена лише loopback-адреса: запускайте clamd поруч із сервісом (sidecar) і оновлюйте бази `freshclam`. `StreamMaxLength` і `MaxFileSize` мають бути не менші за 10 МБ. Без адреси в `dev` файли віддаються без перевірки. `TICKET_SCANNER_TIMEOUT` — `30s`.

Стани: `NEW → ASSIGNED → IN_PROGRESS → RESOLVED`; призначений менеджер може відхилити активний тікет у `REJECTED`. Клієнт із `MESSAGES_SEND` може закрити тікет своєї компанії у `CLOSED`, у тому числі скасувати активне звернення. `RESOLVED`, `REJECTED` і `CLOSED` не приймають нові повідомлення чи обробку; із `RESOLVED`/`REJECTED` клієнт ще може перейти в `CLOSED`. Коментар вирішення або відхилення додається до публічної переписки. Перше прочитання або відповідь менеджера фіксує час реакції; повторне прочитання його зберігає.

Переміщення/деактивація менеджера та вимкнення групи з активними тікетами відхиляються. Спочатку потрібно передати або завершити звернення. Зміна маршрутизації впливає на нові тікети; наявні залишаються у своїй групі. SLA групи зберігається як налаштування; автоматичних ескалацій або фонового SLA-планувальника немає.

## API

Клієнтський префікс: `/api/client/v1/tickets`. Банківський: `/api/bank/v1/tickets`. Пагінація `page` від 0, `size` від 1 до 100; тред упорядкований за часом та UUID. Список тікетів підтримує `status` і `query`; пошук враховує заголовок і публічні повідомлення.

| Метод і шлях після префікса | Клієнт | Менеджер |
| --- | --- | --- |
| `GET /` | Власні тікети | Власні призначення |
| `POST /` | Створити тікет | — |
| `GET /{ticketId}` | Власний тікет | Тікет своєї групи |
| `GET /{ticketId}/thread` | Публічна переписка | Переписка з нотатками |
| `POST /{ticketId}/reply` | Відповідь | Відповідь призначеного менеджера |
| `PUT /{ticketId}/close` | Закрити / оцінити | — |
| `GET /queue` | — | Непризначені звернення своєї групи |
| `POST /{ticketId}/claim` | — | Взяти звернення |
| `PUT /{ticketId}/read` | — | Позначити в роботі |
| `PUT /{ticketId}/reassign` | — | Передати колезі |
| `PUT /{ticketId}/resolve` | — | Вирішити |
| `PUT /{ticketId}/reject` | — | Відхилити |
| `POST /{ticketId}/notes` | — | Внутрішня нотатка |
| `GET /stats`, `GET /group-stats` | — | Статистика менеджера / групи |
| `POST /{ticketId}/messages/{messageId}/attachments` | Файл до свого повідомлення | Файл до свого повідомлення |
| `GET /{ticketId}/messages/{messageId}/attachments` | Метадані видимих файлів | Метадані файлів |
| `GET /{ticketId}/attachments/{attachmentId}` | Видимий файл | Файл своєї групи |

Довідники: `GET /api/v1/ticket-types`, `GET /api/v1/ticket-topics?type=CREDIT`.

Адміністрування: `/api/bank/v1/ticket-admin`. `GET/POST /groups`, `PUT /groups/{id}`, `GET/POST /topics`, `PUT /topics/{code}`, `GET/PUT /routings`, `GET /managers?groupId=...`, `PUT /managers/{userId}`. ID менеджера — ідентифікатор людини з довіреного Auth. Коди груп і тем незмінні; нові теми додаються без зміни Java enum. Початкова міграція містить 8 груп і 15 тем з джерела, включно з `LOANS → LOANS_SUPPORT_GROUP`. Облікові записи й менеджери автоматично не створюються.

Формати запитів і приклад роботи: [docs/api.md](docs/api.md).

## Автентифікація та інтеграція

Кожен запит використовує Bearer JWT з підписом довіреного issuer. Перевіряються алгоритм, підпис, issuer, audience, строк дії та UUID у `sub`. Потрібні scopes `ticket.client`, `ticket.manager`, `ticket.admin` відповідно до каналу; підтримуються `scope` або `scp`. Scope менеджера не створює членство в групі: воно має бути синхронізоване адміністратором. `X-User-Id`, `X-Manager-Id` і поля ідентичності в тілі не надають доступу. Без конфігурації issuer/JWKS сервіс не запускається.

Це контракт автентифікації нового сервісу. Поточний сусідній `obs-auth-service` видає непрозорі `sub`, використовує `ResolveAccessContext` і не видає ticket-scopes; його токени не сумісні без окремого адаптера або зміни контракту видачі токенів. Банківський Auth також потрібно підключити до описаного контракту. У цьому перенесенні інші репозиторії не змінюються. Поточна модель тікета належить конкретній людині; корпоративна видимість за профілем/членством потребує окремого узгодженого контракту доступу.

## Бекофіс

Працівники працюють зі зверненнями через `obs-backoffice-service`, який викликає gRPC `obs.ticket.v1.TicketBackofficeService` ([контракт](src/main/proto/obs/ticket/v1/ticket_backoffice.proto)). Бекофіс перевіряє сесію, MFA і права працівника; Ticket довіряє лише workload із `TICKET_BACKOFFICE_CALLERS` за mTLS.

- Працівник бачить звернення всіх груп і може взяти будь-яке нове. Під час першого призначення він отримує запис менеджера у групі цього звернення; ліміт, відпустка й вимкнення з `/ticket-admin/managers` діють і тут.
- Відповідає, додає нотатки й файли та завершує звернення лише призначений працівник. `take_over` передає звернення від колеги; право на це перевіряє бекофіс.
- `idempotency_key` зберігає одне повідомлення й один файл на запит, навіть якщо відповідь загубилася.

```bash
export TICKET_GRPC_ENABLED=true            # типово false
export TICKET_GRPC_PORT=9090
export TICKET_BACKOFFICE_CALLERS='spiffe://obs.local/backoffice-service'
export TICKET_TLS_CERTIFICATE='/run/secrets/ticket.crt'
export TICKET_TLS_PRIVATE_KEY='/run/secrets/ticket.key'
export TICKET_TLS_CA='/run/secrets/workload-ca.crt'
```

## Перевірка й запуск

Для запуску потрібен SunJSSE з `X25519MLKEM768` (перевірено на Temurin 25.0.5.1). [Спільна політика TLS 1.3](../obs-tls/README.md) забороняє класичний обмін ключами. Перед прямим викликом Maven виконайте `mvn -f ../obs-tls/pom.xml install`.

Потрібні Java 25, Maven і запущений Docker. Інтеграційні тести самостійно запускають ізольований PostgreSQL 18:

```bash
./scripts/verify.sh
```

Перевіряються справжні Flyway-міграції та JPA, переписка клієнта/менеджера, маршрутизація, ізоляція груп, вкладення й нотатки, стани, оцінка, статистика, конкурентне призначення й ліміти, HTTP-доступ та підписані JWT із тестовим JWKS. Surefire використовує UTC; це також обходить застарілу назву локальної зони `Europe/Kiev` у JDBC для PostgreSQL 18.

```bash
export TICKET_DB_PASSWORD='your-local-password'
docker compose up -d postgres
export TICKET_DB_URL='jdbc:postgresql://localhost:5437/obs_ticket'
export TICKET_DB_USERNAME='obs_ticket'
export TICKET_JWT_ISSUER='https://your-auth.example'
export TICKET_JWT_JWK_SET_URI='https://your-auth.example/.well-known/jwks.json'
SPRING_PROFILES_ACTIVE=dev java -jar target/obs-ticket-service-0.1.0-SNAPSHOT.jar
```

`TICKET_JWT_AUDIENCE` типово `obs-ticket-api`, `TICKET_JWT_ALGORITHM` типово `RS256`; HTTP-порт `TICKET_HTTP_PORT` типово `8080`. Health: `/actuator/health/liveness`, `/actuator/health/readiness`; readiness перевіряє БД. Dockerfile збирає JAR та запускає процес від непривілейованого користувача. У production runtime має отримати лише необхідні права до власної схеми, а міграції можна виконувати окремою роллю.

### Ротація підпису JWT

У режимі `jwt` адресу JWKS та issuer визначає оператор. Для JWKS потрібна кінцева адреса HTTPS без облікових даних і фрагмента URL. Клієнт не переходить за перенаправленнями. Для локальних тестів HTTP дозволено лише на `localhost`, `127.0.0.1` та `[::1]`. Коли надходить токен із новим `kid`, [декодер Spring Security](https://docs.spring.io/spring-security/reference/servlet/oauth2/resource-server/jwt.html) оновлює набір ключів. Дозволені алгоритми визначає локальна конфігурація.

1. Опублікуйте у JWKS довіреного IdP обидва відкриті ключі з різними `kid` і відповідним `alg`. Для нових ключів використовуйте RSA-3072+ або P-384.
2. Увімкніть `TICKET_JWT_ALGORITHM=RS256,ES384` на всіх екземплярах Ticket. Під час переходу код вимагає непорожній `kid` та рівно один відповідний ключ. Перевірки issuer, audience, терміну дії, UUID і прав зберігаються.
3. Після оновлення кешів і перевірки сумісності переведіть IdP на ES384. Дочекайтеся завершення строку дії попередніх токенів з урахуванням часового допуску. Зафіксуйте `TICKET_JWT_ALGORITHM=ES384`, потім приберіть старий ключ з JWKS.

Для звичайної ротації в межах одного алгоритму досить нового `kid` із перекриттям публічних ключів. Клієнтські токени OBS із закодованим `sub` обробляє режим `auth-context`, описаний нижче. Його живі перевірки Auth та Corporate Access незалежні від налаштувань JWKS цього режиму.

## Realtime Gateway

Кожна зміна тікета атомарно записує подію у `ticket.event_outbox`, навіть коли публікацію вимкнено. Подія містить лише UUID тікета, версію, тип зміни, час та знімок адресатів. Текст повідомлень, нотаток, вкладень і токени не передаються. Клієнт отримує персональне посилання у realm `CLIENT`; активні менеджери актуальної групи — у realm `BANK`. Нотатки та їхні вкладення повідомляють лише менеджерам. Великі знімки адресатів діляться на події до 1000 адресатів відповідно до контракту Gateway. Вміст після повідомлення потрібно отримувати через REST, де повторно перевіряється доступ.

Для публікації до спільного `obs-realtime-service`:

```bash
export TICKET_REALTIME_ENABLED=true
export TICKET_REALTIME_TARGET='dns:///obs-realtime-service:9095'
export TICKET_REALTIME_TLS_CERTIFICATE='/run/secrets/ticket.crt'
export TICKET_REALTIME_TLS_PRIVATE_KEY='/run/secrets/ticket.key'
export TICKET_REALTIME_TLS_CA='/run/secrets/workload-ca.crt'
```

За замовчуванням `TICKET_REALTIME_ENABLED=false`; TLS-файли тоді не потрібні. При увімкненні всі файли та target обов'язкові. Сертифікат клієнта має містити URI SAN `spiffe://obs.local/obs-ticket-service` — типовий дозволений workload identity Gateway для Ticket Service, або узгоджене значення `REALTIME_TICKET_PRODUCER`; ім'я сервера у його сертифікаті має відповідати target. TLS перевіряється в обох напрямках. Цей канал не змінює автентифікацію Ticket REST: його UUID користувачів/менеджерів мають відповідати канонічним `user_id` відповідного Auth `ResolveAccessContext`, а адаптер його JWT/scopes лишається окремою інтеграцією, описаною вище.

Працівник публікує до 50 подій за цикл через mTLS gRPC `EventIngressService.PublishEvent`, із deadline 1500 ms на запит. Рядки блокуються `SKIP LOCKED`; для одного тікета публікація дотримується порядку версій. Невдала доставка зберігає спробу та повторюється через 1 s із подвоєнням до 5 min. Однакові повтори використовують незмінний protobuf і UUIDv7; відповідь Gateway `accepted=false` означає успішно прийнятий раніше повтор. Збої Gateway не переривають створення чи зміну тікетів. Доставлені записи з `sent_at` залишаються для операційного контролю; їх очищення потрібно включити у політику зберігання БД.

## Межі перенесення

Логіка тікетів адаптована до окремих `Ticket` і `TicketMessage`; дублювання стану тікета в кожній відповіді усунене. Нові REST-маршрути й DTO не є сумісною заміною старих `/api/v1/messages`. Міграції створюють нову БД, історичні дані джерела не копіюються.

Рекламні кампанії, масові розсилки, внутрішні повідомлення поза тікетами, загальні notification/email/Redis-сервіси та незавершені communication-permit квоти залишаються поза цим сервісом. Переписка доступна через REST; realtime-посилання доставляє окремий Gateway. Розгортання та зміни фронтенду не виконувалися.


### Корпоративний Auth context

Опційний `TICKET_AUTHENTICATION_MODE=auth-context` інтегрує клієнтський канал із Auth і Corporate Access. Потрібні `TICKET_AUTH_ADDRESS`, `TICKET_ACCESS_ADDRESS`, `TICKET_DEPENDENCY_TLS_CERTIFICATE`, `TICKET_DEPENDENCY_TLS_PRIVATE_KEY`, `TICKET_DEPENDENCY_TLS_CA` та allowlist workload у Auth session-readers і Access resource-callers. Кожен запит перевіряє `obs-corporate-api` token, чинність Auth сесії та активне членство Access; identity береться з Auth RPC, клієнт отримує тільки `ticket.client`. Кожна клієнтська дія додатково питає Access `CheckProfilePermission` з `MESSAGES_READ/READ` або `MESSAGES_SEND/SEND` для людини, профілю й компанії з токена; без відповіді Access дія не виконується (503), без корпоративного контексту — 403 `CORPORATE_CONTEXT_REQUIRED`, без дозволу — 403 `MESSAGES_PERMISSION_DENIED`. Тікет належить компанії з токена. Банківські ролі в цьому режимі не видаються. Standalone `jwt` лишається типовим режимом для банківських ролей; клієнтські дії в ньому працюють, лише якщо довірений IdP кладе в токен `profile_id` і `legal_entity_id` і налаштовано ту саму адресу та mTLS Access. Інакше клієнтський канал відмовляє, бо листування завжди належить компанії. Realtime-подія про тікет іде автору й призначеним менеджерам, а не всім колегам автора.

## Центральний аудит

Локальний пакет `ua.obs.ticket.audit` формує `AuditEvent` з контракту `obs-audit-api`. Реальна зміна й запис `ticket.audit_outbox` виконуються в одній транзакції власної БД; replay/no-op не створює нового факту. Відмови бізнес-методів після rollback та відхилені запити на явно визначені mutation endpoints записуються окремо. Звичайні reads не покриваються. Дані повідомлень, документів, секрети й токени не серіалізуються.

Вбудований Kafka relay доставляє raw protobuf JSON до `obs.audit.events.v1` з `acks=all`, idempotence, lease/fencing, повтором незмінного event ID та порядком pending rows одного ключа. Доставка at-least-once; consumer дедуплікує event ID. Спочатку розгорнути сумісний audit consumer, включно з підтримкою ANONYMOUS, і topic/producer ACL, потім цей сервіс.

- `OBS_AUDIT_RELAY_ENABLED` (типово `true`) керує relay; `false` зупиняє доставку, але outbox продовжує накопичуватися.
- `OBS_AUDIT_POLL_INTERVAL_MS` (1000), `OBS_AUDIT_BATCH_SIZE` (100), `OBS_AUDIT_PUBLISH_TIMEOUT_MS` (10000) задають межі relay.
- Kafka bootstrap: `OBS_AUDIT_KAFKA_BOOTSTRAP_SERVERS` (типово `kafka:9092`). TLS/SASL налаштовуються стандартними `spring.kafka` properties.
- Контролювати pending backlog/oldest row та карантин consumer; недоступність самої БД може унеможливити запис відмови й залишає bounded operational error у журналі.

Docker build context — батьківська директорія `banking`; Dockerfile збирає локальний audit API перед сервісом. `scripts/verify.sh` також встановлює API перед перевірками.
