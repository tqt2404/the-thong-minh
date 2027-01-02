package com.card;

import javacard.framework.ISO7816;
import javacard.framework.ISOException;
import javacard.framework.Util;

public class CardModel {

    // Kích thước mỗi trường mã hóa AES-CBC: 16 byte IV ngẫu nhiên + 32 byte bản mã = 48 byte
    private static final short ENCRYPTED_SIZE = 48;

    private final byte[] id;           // Mã định danh thẻ trong CSDL (32 byte bản rõ, đệm 0x00)
    private final byte[] idCard;       // Số CCCD/CMND chủ thẻ (48 byte AES-CBC)
    private final byte[] fullName;     // Họ tên chủ thẻ (48 byte AES-CBC)
    private final byte[] dateOfBirth;  // Ngày sinh (48 byte AES-CBC)
    private final byte[] address;      // Địa chỉ (48 byte AES-CBC)
    private final byte[] phoneNumber;  // Số điện thoại (48 byte AES-CBC)
    private final byte[] money;        // Số dư dạng chuỗi ASCII (48 byte AES-CBC)
    private final byte[] expired;      // Hạn vé tháng dạng chuỗi ASCII bản rõ (48 byte, đệm 0x00)

    private final Avatar avatar;

    private final byte[] backendPublicKey;
    private short backendPublicKeyLen = 0;

    private boolean isInside;
    private final byte[] entryTime;

    public CardModel() {
        id = new byte[32];

        // Các trường thông tin cá nhân và số dư mã hóa AES-CBC (16B IV + 32B bản mã)
        idCard = new byte[ENCRYPTED_SIZE];
        fullName = new byte[ENCRYPTED_SIZE];
        dateOfBirth = new byte[ENCRYPTED_SIZE];
        address = new byte[ENCRYPTED_SIZE];
        phoneNumber = new byte[ENCRYPTED_SIZE];
        money = new byte[ENCRYPTED_SIZE];

        // Trường hạn vé tháng lưu bản rõ (cấp phát 48 byte cố định)
        expired = new byte[ENCRYPTED_SIZE];

        avatar = new Avatar((short) 8192);

        // Bộ đệm lưu khóa công khai RSA-512 của Backend ([modLen(1)][modulus(64)][expLen(1)][exponent], tối đa 200 byte)
        backendPublicKey = new byte[200];

        isInside = false;
        entryTime = new byte[8];
        Util.arrayFillNonAtomic(entryTime, (short) 0, (short) 8, (byte) 0x00);
    }

    public void setBackendPublicKey(byte[] buffer, short offset, short length) {
        if (length > backendPublicKey.length) {
            ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
        }
        Util.arrayCopy(buffer, offset, backendPublicKey, (short) 0, length);
        backendPublicKeyLen = length;
    }

    public byte[] getBackendPublicKey() {
        return backendPublicKey;
    }

    public short getBackendPublicKeyLen() {
        return backendPublicKeyLen;
    }

    public void setId(byte[] buffer, short offset, short length) {
        if (length > id.length) ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
        Util.arrayFillNonAtomic(id, (short) 0, (short) id.length, (byte) 0x00);
        Util.arrayCopy(buffer, offset, id, (short) 0, length);
    }

    public byte[] getId() {
        return id;
    }

    // --- Getter/Setter cho các trường mã hóa AES-CBC (48 byte) ---

    public void setIdCard(byte[] buffer, short offset, short length) {
        if (length > ENCRYPTED_SIZE) ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
        Util.arrayCopy(buffer, offset, idCard, (short) 0, length);
    }

    public byte[] getIdCard() {
        return idCard;
    }

    public void setFullName(byte[] buffer, short offset, short length) {
        if (length > ENCRYPTED_SIZE) ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
        Util.arrayCopy(buffer, offset, fullName, (short) 0, length);
    }

    public byte[] getFullName() {
        return fullName;
    }

    public void setDateOfBirth(byte[] buffer, short offset, short length) {
        if (length > ENCRYPTED_SIZE) ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
        Util.arrayCopy(buffer, offset, dateOfBirth, (short) 0, length);
    }

    public byte[] getDateOfBirth() {
        return dateOfBirth;
    }

    public void setAddress(byte[] buffer, short offset, short length) {
        if (length > ENCRYPTED_SIZE) ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
        Util.arrayCopy(buffer, offset, address, (short) 0, length);
    }

    public byte[] getAddress() {
        return address;
    }

    public void setPhoneNumber(byte[] buffer, short offset, short length) {
        if (length > ENCRYPTED_SIZE) ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
        Util.arrayCopy(buffer, offset, phoneNumber, (short) 0, length);
    }

    public byte[] getPhoneNumber() {
        return phoneNumber;
    }

    public void setMoney(byte[] buffer, short offset, short length) {
        if (length > ENCRYPTED_SIZE) ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
        Util.arrayCopy(buffer, offset, money, (short) 0, length);
    }

    public byte[] getMoney() {
        return money;
    }

    // --- Getter/Setter cho trường hạn vé tháng bản rõ (48 byte) ---

    public void setExpired(byte[] buffer, short offset, short length) {
        if (length > ENCRYPTED_SIZE) ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
        Util.arrayFillNonAtomic(expired, (short) 0, ENCRYPTED_SIZE, (byte) 0x00);
        Util.arrayCopy(buffer, offset, expired, (short) 0, length);
    }

    public byte[] getExpired() {
        return expired;
    }

    // --- Avatar & trạng thái cổng ra/vào ---

    public Avatar getAvatar() {
        return avatar;
    }

    public boolean getIsInside() {
        return isInside;
    }

    public void setIsInside(boolean inside) {
        isInside = inside;
    }

    public byte[] getEntryTime() {
        return entryTime;
    }

    public void setEntryTime(byte[] buffer, short offset, short length) {
        if (length != 8) {
            ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
        }
        Util.arrayCopy(buffer, offset, entryTime, (short) 0, (short) 8);
    }
}
