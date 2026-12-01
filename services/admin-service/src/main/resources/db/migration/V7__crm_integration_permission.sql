-- Подключение внешней CRM (Битрикс24) — личная настройка, а не админская:
-- каждый сотрудник привязывает свою учётку к своей CRM. По умолчанию право
-- есть у тех, кто и так работает с календарём и сделками; администратор
-- может снять его в RBAC.
INSERT INTO group_permissions (group_id, permission)
SELECT id, 'CRM_INTEGRATIONS_MANAGE' FROM user_groups
WHERE code IN ('ADMIN', 'DIRECTOR', 'MANAGER')
ON CONFLICT DO NOTHING;
