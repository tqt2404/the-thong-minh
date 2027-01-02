package com.card;

import javacard.framework.ISO7816;
import javacard.framework.ISOException;
import javacard.framework.JCSystem;
import javacard.framework.Util;
import javacard.security.MessageDigest;
import javacard.security.RandomData;

public class PIN {
    private static final short SALT_LENGTH = 16;
    private static final short KEY_LENGTH = 16;
    private static final short ITERATIONS = 50;

    private final byte[] pinHash;
    private final byte[] salt;

    // Khóa KEK 16 byte dẫn xuất từ (PIN/Secret + salt), chỉ lưu trên RAM trong phiên làm việc
    private final byte[] derivedKey;
    // Bộ đệm RAM tạm thời để tính SHA-256 khi đối chiếu
    private final byte[] tempHashBuffer;

    private byte tryLimit;
    private byte triesRemaining;
    private boolean isValidated;

    private final MessageDigest messageDigest;
    private final PBKDF2 pbkdf2;
    private final RandomData random;

    public PIN(byte[] pinBuffer, short pinOffset, short pinLength, byte tryLimit, PBKDF2 pbkdf2Engine) {
        this.pinHash = new byte[32];
        this.salt = new byte[SALT_LENGTH];

        this.derivedKey = JCSystem.makeTransientByteArray(KEY_LENGTH, JCSystem.CLEAR_ON_RESET);
        this.tempHashBuffer = JCSystem.makeTransientByteArray((short) 32, JCSystem.CLEAR_ON_RESET);

        this.tryLimit = tryLimit;
        this.triesRemaining = tryLimit;
        this.isValidated = false;

        this.messageDigest = MessageDigest.getInstance(MessageDigest.ALG_SHA_256, false);
        this.pbkdf2 = pbkdf2Engine;
        this.random = RandomData.getInstance(RandomData.ALG_SECURE_RANDOM);

        // 1. Sinh salt ngẫu nhiên 16 byte riêng cho đối tượng xác thực này
        random.generateData(salt, (short) 0, SALT_LENGTH);

        // 2. Lưu mã băm SHA-256 để kiểm tra xác thực nhanh
        messageDigest.doFinal(pinBuffer, pinOffset, pinLength, pinHash, (short) 0);

        // 3. Dẫn xuất khóa KEK bằng PBKDF2 để bọc Master Key
        computeKEK(pinBuffer, pinOffset, pinLength);
    }

    private void computeKEK(byte[] pin, short offset, short length) {
        pbkdf2.deriveKey(
            pin, offset, length,
            salt, (short) 0, SALT_LENGTH,
            ITERATIONS,
            derivedKey, (short) 0
        );
    }

    public boolean match(byte[] buffer, short offset, short length) {
        if (triesRemaining == (byte) 0x00) return false;

        // 1. Kiểm tra mã băm SHA-256; nếu sai thì giảm số lượt thử còn lại
        messageDigest.reset();
        messageDigest.doFinal(buffer, offset, length, tempHashBuffer, (short) 0);
        if (Util.arrayCompare(pinHash, (short) 0, tempHashBuffer, (short) 0, (short) pinHash.length) != 0) {
            triesRemaining--;
            return false;
        }

        // 2. Khớp: khôi phục lượt thử, bật cờ xác thực và dẫn xuất lại KEK vào RAM
        triesRemaining = tryLimit;
        isValidated = true;
        computeKEK(buffer, offset, length);
        return true;
    }

    public void update(byte[] buffer, short offset, short length) {
        if (length < 1) ISOException.throwIt(ISO7816.SW_DATA_INVALID);
        // Cập nhật mã băm SHA-256 mới và tính lại KEK trên salt hiện tại
        messageDigest.reset();
        messageDigest.doFinal(buffer, offset, length, pinHash, (short) 0);
        computeKEK(buffer, offset, length);
        triesRemaining = tryLimit;
    }

    public byte[] getKEK() {
        return derivedKey;
    }

    public byte getTriesRemaining() {
        return triesRemaining;
    }

    // Khôi phục số lượt thử sai về tryLimit và xóa KEK phiên hiện tại
    public void resetPin() {
        triesRemaining = tryLimit;
        isValidated = false;
        Util.arrayFillNonAtomic(derivedKey, (short) 0, KEY_LENGTH, (byte) 0x00);
    }

    // Xóa phiên đăng nhập trong RAM nhưng giữ nguyên số lượt thử còn lại triesRemaining
    public void logout() {
        isValidated = false;
        Util.arrayFillNonAtomic(derivedKey, (short) 0, KEY_LENGTH, (byte) 0x00);
    }

    public boolean isValidated() {
        return isValidated;
    }

    // Đối chiếu mã băm không thay đổi trạng thái/lượt thử (dùng để chặn đổi sang PIN trùng PIN hiện tại)
    public boolean check(byte[] buffer, short offset, short length) {
        messageDigest.reset();
        messageDigest.doFinal(buffer, offset, length, tempHashBuffer, (short) 0);
        return Util.arrayCompare(pinHash, (short) 0, tempHashBuffer, (short) 0, (short) pinHash.length) == 0;
    }
}
