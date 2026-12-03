/**
 * Проверка адреса отправителя: поддельный домен и новый отправитель.
 *
 * Зачем отдельным модулем. Фишинг на почте выглядит не как вирус, а как
 * письмо от «бухгалтерии»: `mаil.ru` с кириллической «а», `gmai1.com` вместо
 * `gmail.com`. Человек читает адрес глазами и не различает их — на это и
 * рассчитано. Проверка должна быть машинной и стоять рядом с адресом.
 *
 * Чего здесь намеренно нет:
 *
 * - **репутации домена и списков блокировки.** Это требует сети и обновляемых
 *   списков; молча устаревший список хуже отсутствующего.
 * - **утверждения «это новый контакт» по всей истории переписки.** В почте нет
 *   дешёвого способа узнать, писали ли нам раньше: список приходит по папкам
 *   и окнами. Утверждать новизну по одному окну — значит ошибаться на каждом
 *   втором письме. Поэтому наружу отдаётся ровно то, что известно:
 *   `seenInFolderWindow`. Интерфейс обязан сказать «в этой папке не
 *   встречался», а не «новый контакт».
 */

/** Домены, которые подделывают чаще всего: их путают в глазах читающего. */
const LOOKALIKE_TARGETS = [
  'mail.ru', 'yandex.ru', 'ya.ru', 'gmail.com', 'googlemail.com',
  'outlook.com', 'hotmail.com', 'yahoo.com', 'icloud.com',
  'sberbank.ru', 'tinkoff.ru', 'alfabank.ru', 'vtb.ru',
  'gosuslugi.ru', 'nalog.gov.ru',
  'corvex.ru', 'corvex.com',
];

/** Буквы, которые выглядят как латинские, — и наоборот. */
const HOMOGLYPHS: Record<string, string> = {
  // кириллица
  а: 'a', е: 'e', о: 'o', р: 'p', с: 'c', у: 'y', х: 'x', к: 'k', м: 'm',
  н: 'h', т: 't', в: 'b', і: 'i', ј: 'j', ѕ: 's', ԁ: 'd', ԛ: 'q', ԝ: 'w',
  // греческий
  α: 'a', ε: 'e', ο: 'o', ρ: 'p', ν: 'v', ι: 'i', κ: 'k', υ: 'u', χ: 'x',
  // латиница, которая читается не так, как выглядит
  ı: 'i', ł: 'l', ǀ: 'l',
};

/** Что считается латиницей и цифрой в домене. */
const LATIN_LETTER = /[a-z0-9]/;

export interface SenderAddress {
  /** Адрес как он написан в письме, без имени. */
  address: string;
  /** Домен после `@` в нижнем регистре. */
  domain: string;
}

export type DomainVerdict =
  /** Обычный домен: ничего сказать не можем и не должны. */
  | { kind: 'ok' }
  /**
   * В одном слове домена смешаны алфавиты: латинская `m` и кириллическая `а`.
   * Настоящий домен так не выглядит — регистратор выдаёт IDN целиком в одном
   * письме.
   */
  | { kind: 'mixed-script'; label: string }
  /** Домен отличается от известного сервиса на одну букву или их путаницу. */
  | { kind: 'lookalike'; similarTo: string };

/**
 * Адрес из заголовка `From`: «Имя <a@b.ru>» → `a@b.ru`.
 *
 * Регистр локальной части сохраняем: он формально значим, и показывать
 * человеку надо то, что написано. Домен нормализуем — он регистронезависим.
 */
export function parseSender(value: string | null | undefined): SenderAddress | null {
  if (!value) return null;
  const match = value.match(/<([^>]+)>/);
  const raw = (match ? match[1] : value).trim();
  if (/[\s<>]/.test(raw)) return null;
  const at = raw.lastIndexOf('@');
  if (at <= 0 || at === raw.length - 1) return null;
  return { address: raw, domain: raw.slice(at + 1).toLowerCase() };
}

/** Привести букву к «скелету»: кириллическая `а` → латинская `a`. */
function skeleton(domain: string): string {
  return Array.from(domain)
    .map((letter) => HOMOGLYPHS[letter] ?? letter)
    .join('')
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .toLowerCase();
}

/**
 * Расстояние Дамерау — Левенштейна: правки, включая перестановку соседних букв.
 *
 * Обычный Левенштейн считает `sberbnak` → `sberbank` за две правки и
 * пропускает такую подделку, хотя для читающего это одно и то же слово.
 * Перестановка — тоже одна правка.
 */
export function editDistance(a: string, b: string): number {
  if (a === b) return 0;
  const rows: number[][] = Array.from({ length: a.length + 1 }, (_, i) =>
    Array.from({ length: b.length + 1 }, (_, j) => (i === 0 ? j : j === 0 ? i : 0)));
  for (let i = 1; i <= a.length; i += 1) {
    for (let j = 1; j <= b.length; j += 1) {
      const cost = a[i - 1] === b[j - 1] ? 0 : 1;
      rows[i][j] = Math.min(rows[i - 1][j] + 1, rows[i][j - 1] + 1, rows[i - 1][j - 1] + cost);
      if (i > 1 && j > 1 && a[i - 1] === b[j - 2] && a[i - 2] === b[j - 1]) {
        rows[i][j] = Math.min(rows[i][j], rows[i - 2][j - 2] + 1);
      }
    }
  }
  return rows[a.length][b.length];
}

/**
 * Замены, которые глаз не видит, а расстояние Левенштейна — тоже.
 *
 * `<rn>` и `m`, `0` и `o`, `1` и `l` — классические подмены: домен
 * `rnicrosoft.com` читается как `microsoft.com`, но отличается на две буквы.
 */
const CONFUSABLES: Array<[RegExp, string]> = [
  [/rn/g, 'm'],
  [/vv/g, 'w'],
  [/0/g, 'o'],
  [/1/g, 'l'],
  [/i/g, 'l'],
];

function collapseConfusables(value: string): string {
  return CONFUSABLES.reduce((acc, [pattern, replacement]) => acc.replace(pattern, replacement), value);
}

/** Первая метка домена: `mail` в `mail.ru`. */
function firstLabel(domain: string): string {
  return domain.split('.')[0] ?? '';
}

/**
 * Что не так с доменом отправителя.
 *
 * Правила намеренно узкие. Предупреждение, которое срабатывает на нормальной
 * почте, через неделю перестают читать, поэтому:
 *
 * - смешение алфавитов проверяется **внутри метки**, а не во всём домене:
 *   `почта.рф` — законный домен, и ругаться на него нельзя;
 * - «похож на известный сервис» — это совпадение скелета, путаница букв или
 *   одна правка, а не «незнакомый домен».
 */
export function checkSenderDomain(
  address: SenderAddress | null,
  targets: string[] = LOOKALIKE_TARGETS,
): DomainVerdict {
  if (!address) return { kind: 'ok' };
  const { domain } = address;

  // 1. Смешение алфавитов внутри одной метки. `mail.рф` — норма; `mаil.ru`,
  //    где «а» кириллическая, — подделка.
  for (const label of domain.split('.')) {
    const hasLatin = Array.from(label).some((letter) => LATIN_LETTER.test(letter));
    const hasOther = Array.from(label).some((letter) => !LATIN_LETTER.test(letter) && letter !== '-');
    if (hasLatin && hasOther) {
      return { kind: 'mixed-script', label };
    }
  }

  // 2. Похож на известный сервис. Сравниваем «скелеты»: кириллическая буква
  //    встаёт на место латинской, диакритика убирается.
  const base = skeleton(domain);
  const collapsed = collapseConfusables(base);
  for (const target of targets) {
    // Тот же домен — это он и есть, ругаться не на что.
    if (domain === target) return { kind: 'ok' };
    const targetSkeleton = skeleton(target);
    if (base === targetSkeleton) return { kind: 'lookalike', similarTo: target };
    if (collapseConfusables(targetSkeleton) === collapsed && base !== targetSkeleton) {
      return { kind: 'lookalike', similarTo: target };
    }
    // Ограничение по длине: у `ya.ru` ближайший сосед — `yan.ru`, и это
    // случайность, а не подделка. Для длинных имён допускаем две правки:
    // опечатку в девятибуквенном слове глазами всё равно не увидеть.
    const labelLength = Math.min(firstLabel(base).length, firstLabel(targetSkeleton).length);
    const limit = labelLength >= 8 ? 2 : labelLength >= 4 ? 1 : 0;
    if (limit > 0 && editDistance(base, targetSkeleton) <= limit) {
      return { kind: 'lookalike', similarTo: target };
    }
  }
  return { kind: 'ok' };
}

export interface SenderCheck {
  address: SenderAddress | null;
  domain: DomainVerdict;
  /** В адресной книге? `null` — книгу не загрузили, и врать «нет» нельзя. */
  inContacts: boolean | null;
  /**
   * Встречался ли адрес в **загруженном окне текущей папки**.
   *
   * `false` — не значит «новый контакт»: письмо могло быть год назад, а в
   * окно не попасть. Именно поэтому интерфейс говорит «нет в этой папке»,
   * а не «новый отправитель».
   */
  seenInFolderWindow: boolean;
  /**
   * Есть ли смысл показывать пометку «незнакомый отправитель»: не в книге и
   * не встречался в окне. Только вместе с {@link scope}.
   */
  unfamiliar: boolean;
}

/**
 * Полная проверка для одного письма.
 *
 * `seenSenders` — адреса из загруженного окна папки (в любом регистре).
 * `inContacts` передаёт вызывающий: адресная книга грузится отдельно, и её
 * отсутствие не должно превращаться в «нет в контактах».
 */
export function checkSender(
  from: string | null | undefined,
  options: {
    seenSenders?: Iterable<string>;
    inContacts?: boolean | null;
    targets?: string[];
  } = {},
): SenderCheck {
  const address = parseSender(from);
  const domain = checkSenderDomain(address, options.targets);
  const known = new Set(Array.from(options.seenSenders ?? [], (item) => item.toLowerCase()));
  const inContacts = options.inContacts ?? null;
  const seenInFolderWindow = address ? known.has(address.address.toLowerCase()) : true;
  return {
    address,
    domain,
    inContacts,
    seenInFolderWindow,
    unfamiliar: inContacts === false && !seenInFolderWindow,
  };
}

/**
 * Человеческое объяснение проблемы с доменом: одна строка, без «возможно».
 *
 * `null` — домен обычный, и говорить нечего. Молчание здесь часть замысла:
 * постоянная плашка приучает не читать её.
 */
export function domainWarningText(verdict: DomainVerdict): string | null {
  if (verdict.kind === 'mixed-script') {
    return 'В адресе отправителя перемешаны латинские и другие буквы — так подделывают известные домены';
  }
  if (verdict.kind === 'lookalike') {
    return `Домен отправителя похож на ${verdict.similarTo}, но не совпадает с ним`;
  }
  return null;
}

/** Подпись для пометки «незнакомый»: без обещаний про всю историю. */
export function unfamiliarText(): string {
  return 'Отправителя нет в контактах и он не встречался в загруженных письмах этой папки';
}
