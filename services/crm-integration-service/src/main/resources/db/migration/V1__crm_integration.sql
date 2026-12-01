-- Подключения к внешним CRM.
--
-- secret_encrypted, а не secret: вебхук Битрикс24 = полный доступ к CRM
-- клиента, поэтому в дампе базы он не должен читаться глазами.
CREATE TABLE crm_integration (
    id               UUID PRIMARY KEY,
    owner_id         UUID         NOT NULL,
    kind             VARCHAR(32)  NOT NULL,
    base_url         VARCHAR(512) NOT NULL,
    secret_encrypted TEXT         NOT NULL,
    target           VARCHAR(32)  NOT NULL DEFAULT 'calendar',
    owner_type_id    INTEGER,
    owner_id_crm     VARCHAR(64),
    enabled          BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    -- один владелец — одно подключение данного вида: иначе событие уйдёт
    -- в две CRM-записи и человек получит дубли встреч
    CONSTRAINT uq_crm_integration_owner_kind UNIQUE (owner_id, kind)
);

CREATE INDEX idx_crm_integration_enabled ON crm_integration (enabled) WHERE enabled;

-- Связка «событие Corvex ↔ запись в CRM».
--
-- Уникальность (integration_id, event_id) — это дедупликация: RabbitMQ
-- доставляет хотя бы один раз, и повторная доставка не должна создать
-- вторую встречу в портале.
CREATE TABLE crm_event_link (
    id             UUID PRIMARY KEY,
    integration_id UUID         NOT NULL REFERENCES crm_integration (id) ON DELETE CASCADE,
    event_id       UUID         NOT NULL,
    remote_id      VARCHAR(128) NOT NULL,
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_crm_event_link UNIQUE (integration_id, event_id)
);

CREATE INDEX idx_crm_event_link_event ON crm_event_link (event_id);
