package ru.corvex.crm.crm;

import org.junit.jupiter.api.Test;

import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CredentialCipherTest {

    private static final byte[] KEY = "0123456789abcdef0123456789abcdef".getBytes();

    @Test
    void roundTripReturnsOriginalSecret() {
        CredentialCipher cipher = new CredentialCipher(KEY);
        String webhook = "https://company.bitrix24.ru/rest/1/abc123secret/";
        String encrypted = cipher.encrypt(webhook);

        assertNotEquals(webhook, encrypted);
        assertFalse(encrypted.contains("abc123secret"));
        assertEquals(webhook, cipher.decrypt(encrypted));
    }

    @Test
    void eachEncryptionUsesFreshIv() {
        CredentialCipher cipher = new CredentialCipher(KEY);
        // Одинаковый открытый текст не должен давать одинаковый шифротекст:
        // иначе по базе видно, у кого одинаковые вебхуки
        assertNotEquals(cipher.encrypt("same"), cipher.encrypt("same"));
    }

    @Test
    void otherKeyCannotDecrypt() {
        CredentialCipher first = new CredentialCipher(KEY);
        CredentialCipher second = new CredentialCipher("fedcba9876543210fedcba9876543210".getBytes());

        String encrypted = first.encrypt("secret");
        assertThrows(IllegalStateException.class, () -> second.decrypt(encrypted));
    }

    @Test
    void tamperedCiphertextIsRejected() {
        CredentialCipher cipher = new CredentialCipher(KEY);
        byte[] packed = Base64.getDecoder().decode(cipher.encrypt("secret"));
        packed[packed.length - 1] ^= 0x01;

        assertThrows(IllegalStateException.class,
                () -> cipher.decrypt(Base64.getEncoder().encodeToString(packed)));
    }

    @Test
    void truncatedValueIsRejected() {
        CredentialCipher cipher = new CredentialCipher(KEY);
        assertThrows(IllegalStateException.class,
                () -> cipher.decrypt(Base64.getEncoder().encodeToString(new byte[4])));
    }

    @Test
    void nullStaysNull() {
        CredentialCipher cipher = new CredentialCipher(KEY);
        assertNull(cipher.encrypt(null));
        assertNull(cipher.decrypt(null));
    }

    @Test
    void missingKeyFailsAtStartup() {
        // Пустой ключ = отказ стартовать, а не «шифрование» нулями
        assertThrows(IllegalStateException.class, () -> new CredentialCipher(""));
        assertThrows(IllegalStateException.class, () -> new CredentialCipher("   "));
    }

    @Test
    void invalidBase64FailsAtStartup() {
        assertThrows(IllegalStateException.class, () -> new CredentialCipher("не-base64-ключ"));
    }

    @Test
    void acceptsOnlyStandardKeyLengths() {
        assertThrows(IllegalStateException.class, () -> new CredentialCipher(new byte[]{1, 2, 3}));
        // 16 байт (AES-128) — допустимо
        CredentialCipher cipher = new CredentialCipher(new byte[16]);
        assertEquals("x", cipher.decrypt(cipher.encrypt("x")));
    }

    @Test
    void keyFromPropertyIsBase64Decoded() {
        String base64 = Base64.getEncoder().encodeToString(KEY);
        CredentialCipher cipher = new CredentialCipher(base64);
        // Другой экземпляр с тем же ключом читает значение — значит декодирование совпадает
        CredentialCipher twin = new CredentialCipher(base64);
        assertEquals("value", twin.decrypt(cipher.encrypt("value")));
    }
}
