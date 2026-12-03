import { describe, expect, it } from 'vitest';
import {
  checkSender,
  checkSenderDomain,
  domainWarningText,
  editDistance,
  parseSender,
  unfamiliarText,
} from './senderTrust';

describe('разбор адреса отправителя', () => {
  it('берёт адрес из «Имя <адрес>» и из голого адреса', () => {
    expect(parseSender('Анна Петрова <anna@company.local>')?.address).toBe('anna@company.local');
    expect(parseSender('anna@company.local')?.address).toBe('anna@company.local');
    expect(parseSender('  <Anna@Company.LOCAL>  ')?.domain).toBe('company.local');
  });

  it('регистр локальной части сохраняет, домен приводит к нижнему', () => {
    // Формально локальная часть регистрозависима: показывать человеку надо
    // ровно то, что написано.
    const parsed = parseSender('Anna.Petrova@Company.LOCAL');
    expect(parsed?.address).toBe('Anna.Petrova@Company.LOCAL');
    expect(parsed?.domain).toBe('company.local');
  });

  it('не считает адресом строку без @ или с пробелом внутри', () => {
    expect(parseSender('Анна Петрова')).toBeNull();
    expect(parseSender('a b@c.ru')).toBeNull();
    expect(parseSender('@company.local')).toBeNull();
    expect(parseSender('anna@')).toBeNull();
    expect(parseSender(null)).toBeNull();
    expect(parseSender('')).toBeNull();
  });
});

describe('поддельный домен', () => {
  it('ловит кириллическую букву внутри латинского слова', () => {
    // Классика: «mаil.ru», где «а» — кириллическая. Глазами не отличить.
    const verdict = checkSenderDomain(parseSender('support@mаil.ru'));
    expect(verdict.kind).toBe('mixed-script');
  });

  it('ловит греческую и другие подмены в одной метке', () => {
    expect(checkSenderDomain(parseSender('x@оutlook.com')).kind).toBe('mixed-script');
    expect(checkSenderDomain(parseSender('x@yаndex.ru')).kind).toBe('mixed-script');
  });

  it('не ругается на законный кириллический домен', () => {
    // «почта.рф» — настоящий домен: кириллица целиком в одной метке.
    // Ложное предупреждение здесь приучило бы не читать предупреждения.
    expect(checkSenderDomain(parseSender('info@почта.рф')).kind).toBe('ok');
    expect(checkSenderDomain(parseSender('info@mail.рф')).kind).toBe('ok');
    expect(checkSenderDomain(parseSender('info@яндекс.рф')).kind).toBe('ok');
  });

  it('ловит домен, отличающийся одной буквой от известного', () => {
    expect(checkSenderDomain(parseSender('x@gmai.com'))).toEqual({
      kind: 'lookalike', similarTo: 'gmail.com',
    });
    expect(checkSenderDomain(parseSender('x@yandx.ru'))).toEqual({
      kind: 'lookalike', similarTo: 'yandex.ru',
    });
    expect(checkSenderDomain(parseSender('x@outlok.com'))).toEqual({
      kind: 'lookalike', similarTo: 'outlook.com',
    });
  });

  it('ловит подмену, которую не видит расстояние Левенштейна', () => {
    // «rn» вместо «m»: rnicrosoft.com читается как microsoft.com, но
    // отличается на две буквы — и обычное сравнение её пропустит.
    expect(checkSenderDomain(parseSender('x@rnail.ru')).kind).toBe('lookalike');
    expect(checkSenderDomain(parseSender('x@yandex.rn'))).toBeDefined();
  });

  it('не трогает домены, которые просто незнакомы', () => {
    // Незнакомый домен — это нормально: почти вся переписка с такими.
    for (const domain of ['company.local', 'partner.example', '1c.ru', 'ya.ru', 'bk.ru']) {
      expect(checkSenderDomain(parseSender(`a@${domain}`)).kind).toBe('ok');
    }
  });

  it('не считает подделкой сам известный домен', () => {
    for (const domain of ['mail.ru', 'gmail.com', 'yandex.ru', 'sberbank.ru']) {
      expect(checkSenderDomain(parseSender(`a@${domain}`)).kind).toBe('ok');
    }
    // Поддомен известного сервиса — тоже он: mail.google.com.
    expect(checkSenderDomain(parseSender('a@mail.google.com')).kind).toBe('ok');
  });

  it('объясняет проблему одной строкой и молчит об обычном домене', () => {
    expect(domainWarningText({ kind: 'ok' })).toBeNull();
    const lookalike = domainWarningText({ kind: 'lookalike', similarTo: 'gmail.com' });
    expect(lookalike).toContain('gmail.com');
    expect(domainWarningText({ kind: 'mixed-script', label: 'mаil' })).toContain('перемешаны');
  });
});

describe('незнакомый отправитель', () => {
  it('в контактах — не помечаем', () => {
    const check = checkSender('Анна <anna@company.local>', {
      inContacts: true,
      seenSenders: [],
    });
    expect(check.unfamiliar).toBe(false);
    expect(check.seenInFolderWindow).toBe(false);
  });

  it('нет в книге, но встречался в окне папки — не помечаем', () => {
    const check = checkSender('anna@company.local', {
      inContacts: false,
      seenSenders: ['ANNA@company.local'],
    });
    expect(check.seenInFolderWindow).toBe(true);
    expect(check.unfamiliar).toBe(false);
  });

  it('нет в книге и не встречался — помечаем, но с оговоркой в тексте', () => {
    const check = checkSender('new@company.local', { inContacts: false, seenSenders: [] });
    expect(check.unfamiliar).toBe(true);
    // Главное: текст не обещает, что отправитель новый «вообще».
    expect(unfamiliarText()).toContain('этой папки');
    expect(unfamiliarText()).not.toContain('новый контакт');
  });

  it('книга не загружена — не утверждаем ни «да», ни «нет»', () => {
    // `null` — это «неизвестно». Превратить его в «нет в контактах» значило
    // бы помечать незнакомыми всех, пока адресная книга грузится.
    const check = checkSender('any@company.local', { inContacts: null, seenSenders: [] });
    expect(check.inContacts).toBeNull();
    expect(check.unfamiliar).toBe(false);
  });

  it('адрес без @ не становится «незнакомым отправителем»', () => {
    const check = checkSender('внутренний отправитель', { inContacts: false, seenSenders: [] });
    expect(check.address).toBeNull();
    expect(check.unfamiliar).toBe(false);
    expect(check.seenInFolderWindow).toBe(true);
  });
});

describe('расстояние между доменами', () => {
  it('считает вставку, удаление и замену', () => {
    expect(editDistance('mail.ru', 'mail.ru')).toBe(0);
    expect(editDistance('gmai.com', 'gmail.com')).toBe(1);
    expect(editDistance('yandx.ru', 'yandex.ru')).toBe(1);
    expect(editDistance('microsoft.com', 'microsoft.co')).toBe(1);
  });
});
