package ru.corvex.crm.crm;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * Шифрование секретов подключения в базе.
 *
 * <p>AES-GCM: он же даёт проверку целостности — испорченный шифротекст не
 * расшифруется в мусор, а честно упадёт. Случайный IV на каждое значение,
 * потому что повторный IV в GCM ломает всю схему.</p>
 *
 * <p>Ключ задаётся в {@code CORVEX_CRM_ENCRYPTION_KEY} (base64, 32 байта).
 * Если ключ не задан, сервис не стартует: молчаливое шифрование нулями хуже
 * отказа, потому что выглядит как защита.</p>
 */
@Component
public class CredentialCipher {

    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    private final SecretKeySpec key;
    private final SecureRandom random = new SecureRandom();

    @Autowired
    public CredentialCipher(@Value("${corvex.crm.encryption-key:}") String base64Key) {
        this(decodeKey(base64Key));
    }

    CredentialCipher(byte[] keyBytes) {
        if (keyBytes == null || (keyBytes.length != 16 && keyBytes.length != 24 && keyBytes.length != 32)) {
            throw new IllegalStateException(
                    "CORVEX_CRM_ENCRYPTION_KEY должен быть base64 от 16, 24 или 32 байт");
        }
        this.key = new SecretKeySpec(keyBytes, "AES");
    }

    private static byte[] decodeKey(String base64Key) {
        if (base64Key == null || base64Key.isBlank()) {
            throw new IllegalStateException(
                    "Не задан CORVEX_CRM_ENCRYPTION_KEY — без него секреты CRM нельзя хранить в базе");
        }
        try {
            return Base64.getDecoder().decode(base64Key.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("CORVEX_CRM_ENCRYPTION_KEY не является корректным base64", e);
        }
    }

    /** Зашифровать: формат {@code base64(iv || ciphertext || tag)}. */
    public String encrypt(String plaintext) {
        if (plaintext == null) {
            return null;
        }
        try {
            byte[] iv = new byte[IV_BYTES];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            byte[] encrypted = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            byte[] packed = new byte[iv.length + encrypted.length];
            System.arraycopy(iv, 0, packed, 0, iv.length);
            System.arraycopy(encrypted, 0, packed, iv.length, encrypted.length);
            return Base64.getEncoder().encodeToString(packed);
        } catch (Exception e) {
            // Текст исключения не содержит ни ключ, ни открытый секрет
            throw new IllegalStateException("Не удалось зашифровать секрет CRM", e);
        }
    }

    /** Расшифровать. Неверный ключ или испорченные данные — исключение, не мусор. */
    public String decrypt(String packed) {
        if (packed == null) {
            return null;
        }
        try {
            byte[] bytes = Base64.getDecoder().decode(packed);
            if (bytes.length <= IV_BYTES) {
                throw new IllegalStateException("Секрет CRM повреждён: слишком короткое значение");
            }
            byte[] iv = new byte[IV_BYTES];
            System.arraycopy(bytes, 0, iv, 0, IV_BYTES);
            byte[] ciphertext = new byte[bytes.length - IV_BYTES];
            System.arraycopy(bytes, IV_BYTES, ciphertext, 0, ciphertext.length);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            return new String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8);
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            // Самая частая причина — сменили ключ, не перешифровав старые записи
            throw new IllegalStateException(
                    "Не удалось расшифровать секрет CRM: неверный ключ или повреждённые данные");
        }
    }
}
