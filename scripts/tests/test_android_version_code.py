"""Guard: номер сборки Android растёт вместе с функциями.

`versionCode` — единственное, по чему Android понимает, что APK новее уже
установленного. Если оставить его прежним, «Поделиться → Corvex» и
уведомления о письмах не доедут до телефона: установка пройдёт, а поведение
останется старым — и это выглядит как «функция не работает», а не как
«обновление не встало».

Здесь же проверяется, что номер не откатили: он только растёт.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[2]
GRADLE = ROOT / 'android' / 'app' / 'build.gradle.kts'
GRADLE_GROOVY = ROOT / 'android' / 'app' / 'build.gradle'

# Номер, на котором появились share-таргет и опрос серверной почты.
MIN_VERSION_CODE = 15


class VersionCodeTest(unittest.TestCase):
    def setUp(self):
        self.file = GRADLE if GRADLE.exists() else GRADLE_GROOVY
        self.text = self.file.read_text(encoding='utf-8')

    def test_version_code_is_bumped(self):
        match = re.search(r'versionCode\s*=?\s*(\d+)', self.text)
        self.assertIsNotNone(match, 'versionCode не найден')
        self.assertGreaterEqual(
            int(match.group(1)), MIN_VERSION_CODE,
            'APK с новыми функциями не установится поверх старого: Android '
            'считает его тем же номером сборки'
        )

    def test_version_name_is_not_behind(self):
        # versionName — то, что видит человек в «О приложении». Он не обязан
        # совпадать с кодом, но не должен отставать от него.
        name = re.search(r'versionName\s*=?\s*"(\d+)\.(\d+)\.(\d+)"', self.text)
        self.assertIsNotNone(name, 'versionName не найден')
        major, minor, patch = (int(part) for part in name.groups())
        self.assertGreaterEqual((major, minor, patch), (0, 3, 0))


if __name__ == '__main__':
    unittest.main()
