// @vitest-environment jsdom
import { act } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { mailApi, type MailFolderView, type MailMessageListItem } from '../../api/mailApi';
import { contactsApi } from '../../api/contactsApi';
import { useLocaleStore } from '../../i18n';
import { useSession } from '../../store/sessionStore';
import MailPage from './MailPage';

/**
 * Предупреждение о поддельном домене в открытом письме.
 *
 * Проверяется не «плашка есть», а то, на что человек будет опираться:
 *   1. поддельный домен — видимое предупреждение с названием настоящего;
 *   2. обычный домен — ничего, иначе предупреждения перестают читать;
 *   3. незнакомый отправитель — отдельная пометка, и она не появляется,
 *      пока адресная книга не загружена (иначе «незнакомы» все подряд).
 */

const folders: MailFolderView[] = [
  { id: 'inbox-id', name: 'Inbox', specialUse: 'INBOX', total: 2, unread: 0 },
];

function message(id: string, sender: string): MailMessageListItem {
  return {
    id, folderId: 'inbox-id', uid: 1, sender,
    subject: 'Договор', snippet: 'Во вложении', date: '2026-10-19T10:00:00Z',
    sizeBytes: 100, seen: true, flagged: false, answered: false, hasAttachments: false,
    avStatus: 'CLEAN', spamScore: null,
  };
}

let container: HTMLDivElement;
let root: Root;

async function flush() {
  await act(async () => { await Promise.resolve(); await Promise.resolve(); await Promise.resolve(); });
}

beforeEach(() => {
  (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
  localStorage.clear();
  useLocaleStore.setState({ locale: 'ru' });
  useSession.getState().setSession({
    id: 'me', displayName: 'Me', email: 'me@example.com', groups: [], permissions: ['MAIL_READ_OWN'],
  }, false);
  vi.spyOn(mailApi, 'folders').mockResolvedValue(folders);
  vi.spyOn(mailApi, 'quota').mockResolvedValue({ usedBytes: 0, quotaBytes: 0, messageCount: 0 });
  container = document.createElement('div');
  document.body.appendChild(container);
  root = createRoot(container);
});

afterEach(async () => {
  await act(async () => root.unmount());
  container.remove();
  localStorage.clear();
  useSession.getState().clearSession();
  vi.restoreAllMocks();
});

async function openMail(list: MailMessageListItem[]) {
  vi.spyOn(mailApi, 'messages').mockResolvedValue(list);
  vi.spyOn(mailApi, 'message').mockResolvedValue({
    summary: list[0], to: [], cc: [], bodyText: 'Body', bodyHtml: null, attachments: [],
  });
  await act(async () => root.render(<MemoryRouter initialEntries={['/mail']}><MailPage /></MemoryRouter>));
  await flush();
  const row = container.querySelector('[data-mail-id]') as HTMLElement | null;
  expect(row).toBeTruthy();
  await act(async () => { row!.click(); await Promise.resolve(); });
  await flush();
}

/** Плашка требует загрузки адресной книги: без неё мы не знаем «свой/чужой». */
async function waitForWarning(kind: 'domain' | 'unfamiliar') {
  for (let attempt = 0; attempt < 20; attempt += 1) {
    const found = container.querySelector(`[data-sender-warning="${kind}"]`);
    if (found) return found;
    await act(async () => { await new Promise((resolve) => setTimeout(resolve, 5)); });
  }
  return null;
}

describe('подозрительный домен отправителя', () => {
  it('показывает предупреждение и называет домен, на который это похоже', async () => {
    vi.spyOn(contactsApi, 'list').mockResolvedValue([]);
    // «mаil.ru»: «а» — кириллическая. Глазами не отличить от mail.ru.
    await openMail([message('m-1', 'Бухгалтерия <buh@mаil.ru>')]);

    const warning = await waitForWarning('domain');
    expect(warning).toBeTruthy();
    expect(warning!.textContent).toContain('Подозрительный домен');
    expect(warning!.textContent).toContain('перемешаны');
    // Предупреждение — не только цвет: оно должно читаться и скринридером.
    expect(warning!.getAttribute('role')).toBe('alert');
  });

  it('ловит домен, отличающийся одной буквой', async () => {
    vi.spyOn(contactsApi, 'list').mockResolvedValue([]);
    await openMail([message('m-1', 'Банк <no-reply@sberbnak.ru>')]);

    const warning = await waitForWarning('domain');
    expect(warning).toBeTruthy();
    expect(warning!.textContent).toContain('sberbank.ru');
  });

  it('молчит об обычном домене — иначе предупреждения перестают читать', async () => {
    vi.spyOn(contactsApi, 'list').mockResolvedValue([]);
    await openMail([message('m-1', 'Анна <anna@company.local>')]);
    // Даём шанс появиться: проверяем отсутствие, а не гонку.
    await act(async () => { await new Promise((resolve) => setTimeout(resolve, 30)); });

    expect(container.querySelector('[data-sender-warning="domain"]')).toBeNull();
  });

  it('не ругается на законный кириллический домен', async () => {
    vi.spyOn(contactsApi, 'list').mockResolvedValue([]);
    await openMail([message('m-1', 'Поддержка <help@почта.рф>')]);
    await act(async () => { await new Promise((resolve) => setTimeout(resolve, 30)); });

    expect(container.querySelector('[data-sender-warning="domain"]')).toBeNull();
  });
});

describe('незнакомый отправитель', () => {
  it('помечает, если адреса нет в книге и в загруженных письмах', async () => {
    vi.spyOn(contactsApi, 'list').mockResolvedValue([]);
    await openMail([message('m-1', 'Новый <new@company.local>')]);

    const badge = await waitForWarning('unfamiliar');
    expect(badge).toBeTruthy();
    expect(badge!.textContent).toContain('Незнакомый');
    // В подсказке — честная область истории, а не «новый контакт».
    expect(badge!.getAttribute('title')).toContain('этой папки');
  });

  it('не помечает, если адрес уже в контактах', async () => {
    vi.spyOn(contactsApi, 'list').mockResolvedValue([{
      id: '11111111-1111-4111-8111-111111111111',
      displayName: 'Alice', email: 'alice@example.com',
      phone: null, organization: null, jobTitle: null, note: null, groupName: null,
      source: 'MANUAL', createdAt: '2026-04-01T10:00:00Z', updatedAt: '2026-04-01T10:00:00Z',
    }]);
    await openMail([message('m-1', 'Alice <alice@example.com>')]);
    await act(async () => { await new Promise((resolve) => setTimeout(resolve, 30)); });

    expect(container.querySelector('[data-sender-warning="unfamiliar"]')).toBeNull();
  });

  it('не помечает, если книга ещё не загружена', async () => {
    // `null` — «неизвестно». Иначе все отправители были бы «незнакомыми»
    // первые секунды после открытия почты.
    vi.spyOn(contactsApi, 'list').mockReturnValue(new Promise(() => undefined));
    await openMail([message('m-1', 'Новый <new@company.local>')]);
    await act(async () => { await new Promise((resolve) => setTimeout(resolve, 30)); });

    expect(container.querySelector('[data-sender-warning="unfamiliar"]')).toBeNull();
  });
});
