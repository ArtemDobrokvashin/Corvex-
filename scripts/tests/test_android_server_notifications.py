"""Guard: уведомления о новых письмах работают и для сервера Corvex.

`MailSyncWorker` умел только IMAP: при пустом `imapEmail` он выходил сразу, а
для серверного аккаунта это всегда так. То есть человек в оболочке не получал
уведомлений о письмах вообще — и заметить это можно было только через неделю
молчания.

Здесь проверяется связка, а не реализация: воркер не выходит для серверного
аккаунта, ходит в `MailApi`, сравнивает идентификаторы (а не число
непрочитанных) и не смешивает память IMAP с памятью сервера.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[2]
MAIN = ROOT / 'android' / 'app' / 'src' / 'main' / 'java' / 'com' / 'corvex' / 'mobile'
WORKER = MAIN / 'data' / 'worker' / 'MailSyncWorker.kt'
SYNC = MAIN / 'data' / 'notifications' / 'ServerMailSync.kt'


class ServerNotificationsTest(unittest.TestCase):
    def setUp(self):
        self.worker = WORKER.read_text(encoding='utf-8')
        self.sync = SYNC.read_text(encoding='utf-8')

    def test_server_account_is_polled(self):
        # Раньше здесь стоял `return Result.success()` для всех, у кого нет
        # imapEmail, то есть для серверного аккаунта — всегда.
        block = self.worker[self.worker.index('if (tokenStore.imapEmail.isNullOrBlank())'):]
        block = block[:block.index('\n        }')]
        self.assertIn('syncServerMail', block, 'серверный аккаунт снова остаётся без проверки')

    def test_mail_api_is_reachable_from_the_worker(self):
        self.assertIn('fun mailApi(): MailApi', self.worker)
        self.assertIn('retrofit.create(MailApi::class.java)',
                      (MAIN / 'di' / 'NetworkModule.kt').read_text(encoding='utf-8'))

    def test_new_mail_is_compared_by_id_not_by_count(self):
        # Счётчик непрочитанных меняется и при чтении письма: разница по
        # счётчику не увидит новое письмо после прочитанного.
        self.assertIn('NewMailDiff.fresh', self.worker)
        self.assertIn('it.id !in previous', self.sync)

    def test_first_run_only_remembers(self):
        # После установки «30 новых писем» — это не новость, а поломка.
        self.assertIn('if (previous != null) notifyIfNew', self.worker)

    def test_imap_and_server_keep_separate_state(self):
        # У IMAP и сервера разные идентификаторы: общий набор «известных»
        # смешал бы их и после переключения ящика сообщил бы обо всей пачке.
        self.assertIn('PREFS_SERVER', self.worker)
        self.assertNotEqual(
            re.search(r'private const val PREFS = "([^"]+)"', self.worker).group(1),
            re.search(r'private const val PREFS_SERVER = "([^"]+)"', self.worker).group(1),
        )

    def test_inbox_is_found_by_name_not_guessed(self):
        # Идентификаторы папок на сервере — не имена: «INBOX» — соглашение
        # IMAP, а не Corvex.
        self.assertIn('isInboxName', self.sync)
        self.assertIn('"входящие"', self.sync)


if __name__ == '__main__':
    unittest.main()
