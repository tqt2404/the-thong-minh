package com.card;

import javacard.framework.JCSystem;
import javacard.framework.Util;
import javacard.security.MessageDigest;

public class PBKDF2 {
    private static final short BLOCK_SIZE = 64;
    private static final short HASH_SIZE = 32;
    private static final short AES_128_KEY_SIZE = 16;
    private static final short SALT_LEN_DEFAULT = 16;

    private final MessageDigest sha256;

    private final byte[] ipad;
    private final byte[] opad;
    private final byte[] innerHash;

    private final byte[] tempU;
    private final byte[] tempResult;
    private final byte[] tempSaltCounter;

    public PBKDF2() {
        sha256 = MessageDigest.getInstance(MessageDigest.ALG_SHA_256, false);

        ipad = JCSystem.makeTransientByteArray(BLOCK_SIZE, JCSystem.CLEAR_ON_RESET);
        opad = JCSystem.makeTransientByteArray(BLOCK_SIZE, JCSystem.CLEAR_ON_RESET);
        innerHash = JCSystem.makeTransientByteArray(HASH_SIZE, JCSystem.CLEAR_ON_RESET);

        tempU = JCSystem.makeTransientByteArray(HASH_SIZE, JCSystem.CLEAR_ON_RESET);
        tempResult = JCSystem.makeTransientByteArray(HASH_SIZE, JCSystem.CLEAR_ON_RESET);
        // Bộ đệm chứa Salt (tối đa 16 byte) + chỉ số khối 4 byte (00 00 00 01) = 20 byte
        tempSaltCounter = JCSystem.makeTransientByteArray((short) (SALT_LEN_DEFAULT + 4), JCSystem.CLEAR_ON_RESET);
    }

    private void hmac(byte[] key, short keyOff, short keyLen,
                      byte[] data, short dataOff, short dataLen,
                      byte[] output, short outOff) {
        sha256.reset();
        Util.arrayFillNonAtomic(ipad, (short) 0, BLOCK_SIZE, (byte) 0x00);
        Util.arrayFillNonAtomic(opad, (short) 0, BLOCK_SIZE, (byte) 0x00);
        Util.arrayFillNonAtomic(innerHash, (short) 0, HASH_SIZE, (byte) 0x00);

        if (keyLen <= BLOCK_SIZE) {
            Util.arrayCopyNonAtomic(key, keyOff, ipad, (short) 0, keyLen);
            Util.arrayCopyNonAtomic(key, keyOff, opad, (short) 0, keyLen);
        } else {
            sha256.reset();
            sha256.doFinal(key, keyOff, keyLen, ipad, (short) 0);
            Util.arrayCopyNonAtomic(ipad, (short) 0, opad, (short) 0, HASH_SIZE);
        }

        // XOR khóa với hằng số ipad (0x36) và opad (0x5C) theo chuẩn HMAC-SHA256
        for (short i = 0; i < BLOCK_SIZE; i++) {
            ipad[i] ^= (byte) 0x36;
            opad[i] ^= (byte) 0x5c;
        }

        // Bước 1: Inner hash = SHA256(ipad || data)
        sha256.reset();
        sha256.update(ipad, (short) 0, BLOCK_SIZE);
        sha256.doFinal(data, dataOff, dataLen, innerHash, (short) 0);

        // Bước 2: Outer hash = SHA256(opad || innerHash)
        sha256.reset();
        sha256.update(opad, (short) 0, BLOCK_SIZE);
        sha256.doFinal(innerHash, (short) 0, HASH_SIZE, output, outOff);
    }

    // Dẫn xuất khóa KEK 16 byte (AES-128) bằng PBKDF2-HMAC-SHA256 với số vòng lặp iterations (PIN dùng 50 vòng):
    // - Ghép salt || 00 00 00 01 và tính U1 = HMAC-SHA256(password, salt || 1)
    // - Lặp (iterations - 1) vòng tiếp theo: Ui = HMAC-SHA256(password, U_{i-1}), XOR dồn vào tempResult
    // - Trích 16 byte đầu của tempResult làm khóa KEK bọc/mở Master Key
    public void deriveKey(byte[] password, short passwordOff, short passwordLen,
                          byte[] salt, short saltOff, short saltLen,
                          short iterations,
                          byte[] output, short outOff) {
        Util.arrayFillNonAtomic(tempU, (short) 0, HASH_SIZE, (byte) 0x00);
        Util.arrayFillNonAtomic(tempResult, (short) 0, HASH_SIZE, (byte) 0x00);
        Util.arrayFillNonAtomic(tempSaltCounter, (short) 0, (short) tempSaltCounter.length, (byte) 0x00);

        Util.arrayCopyNonAtomic(salt, saltOff, tempSaltCounter, (short) 0, saltLen);
        tempSaltCounter[saltLen] = 0;
        tempSaltCounter[(short) (saltLen + 1)] = 0;
        tempSaltCounter[(short) (saltLen + 2)] = 0;
        tempSaltCounter[(short) (saltLen + 3)] = 1;

        short saltCounterLen = (short) (saltLen + 4);

        hmac(password, passwordOff, passwordLen,
             tempSaltCounter, (short) 0, saltCounterLen,
             tempU, (short) 0);

        Util.arrayCopyNonAtomic(tempU, (short) 0, tempResult, (short) 0, HASH_SIZE);

        for (short i = 1; i < iterations; i++) {
            hmac(password, passwordOff, passwordLen,
                 tempU, (short) 0, HASH_SIZE,
                 tempU, (short) 0);

            for (short j = 0; j < HASH_SIZE; j++) {
                tempResult[j] ^= tempU[j];
            }
        }

        Util.arrayCopyNonAtomic(tempResult, (short) 0, output, outOff, AES_128_KEY_SIZE);
    }
}
