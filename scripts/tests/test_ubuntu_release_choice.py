"""Guard: документация не отправляет на не-LTS Ubuntu.

Стек требует LTS: промежуточный выпуск (25.04, 25.10) живёт 9 месяцев, и
почтовый сервер с паролями и перепиской перестаёт получать обновления
безопасности через полгода после установки. Это не стилистика — это
эксплуатационный дефект, который заметят через полгода, а не при установке.

Проверяется:
* выбранная версия — 24.04 LTS;
* в установщике явно сказано «Server», а не Desktop (графика съедает RAM,
  которая нужна контейнерам);
* про 22.04 сказано, что она тоже работает, но поддержка короче — иначе
  человек с готовой 22.04 решит, что переустанавливать обязательно;
* LUKS не рекомендуется на сервере без KVM: иначе после перезагрузки сервер
  не поднимется без ввода пароля руками.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[2]
UBUNTU = ROOT / 'docs' / 'UBUNTU.md'


class UbuntuReleaseTest(unittest.TestCase):
    def setUp(self):
        self.text = UBUNTU.read_text(encoding='utf-8')
        self.section = self.text[:self.text.index('## 1. Подготовка хоста')]

    def test_lts_is_the_recommendation(self):
        self.assertIn('24.04 LTS', self.section)
        self.assertIn('LTS', self.section)

    def test_interim_releases_are_explained_away(self):
        self.assertIn('25.04', self.section, 'нет объяснения, почему не промежуточный выпуск')
        self.assertIn('9 месяцев', self.section)

    def test_server_not_desktop(self):
        self.assertIn('Ubuntu Server', self.section)
        self.assertIn('Desktop', self.section)

    def test_2204_is_still_supported(self):
        # Готовая 22.04 — не повод переустанавливать: стек на ней работает.
        self.assertIn('22.04', self.section)
        self.assertIn('работает', self.section)

    def test_luks_warning_is_present(self):
        self.assertIn('LUKS', self.section)
        self.assertIn('не включать', self.section)

    def test_no_interim_version_pinned_as_target(self):
        # «Ставьте 25.10» было бы ошибкой на год вперёд.
        self.assertNotRegex(self.section, r'ставьте\s+25\.')


if __name__ == '__main__':
    unittest.main()
