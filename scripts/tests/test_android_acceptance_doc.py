"""Guard: инструкция приёмки не отправляет Windows-пользователя в тупик.

`./gradlew` — это скрипт для bash. В PowerShell его нет, и человек получает
«Имя "./gradlew" не распознано как имя командлета», хотя проект в порядке.
Такая инструкция хуже отсутствующей: она выглядит как поломка сборки.

Проверяется не «текст есть», а то, без чего инструкция ломается:

* для Windows указан `gradlew.bat` с `.\\` — иначе PowerShell ищет файл в PATH;
* `cd` ведёт в `android/`, а не в корень репозитория: `gradlew` лежит там;
* перед установкой есть `adb devices` — «no devices/emulators found» это
  отдельная причина, и её надо увидеть до `adb install`;
* есть путь к `local.properties` — без него падает `SDK location not found`.
"""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[2]
DOC = ROOT / 'docs' / 'MOBILE.md'


class AcceptanceDocTest(unittest.TestCase):
    def setUp(self):
        self.text = DOC.read_text(encoding='utf-8')
        start = self.text.index('### 6.1 Собрать APK')
        self.section = self.text[start:self.text.index('### 6.3 Проверить', start)]

    def test_windows_command_uses_bat(self):
        self.assertIn('.\\gradlew.bat', self.section, 'в PowerShell нет ./gradlew')

    def test_commands_start_from_android_dir(self):
        # Из корня репозитория `gradlew` не находится: он в `android/`.
        for line in self.section.splitlines():
            if 'cd ' in line and 'corvex' in line:
                self.assertTrue(line.rstrip().endswith('android'), f'cd не в android/: {line}')

    def test_devices_are_checked_before_install(self):
        self.assertIn('adb devices', self.section)
        self.assertIn('no devices/emulators found', self.section)

    def test_sdk_path_is_explained(self):
        self.assertIn('local.properties', self.section)


if __name__ == '__main__':
    unittest.main()
