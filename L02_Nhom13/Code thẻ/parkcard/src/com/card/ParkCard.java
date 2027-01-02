package com.card;

import javacard.framework.APDU;
import javacard.framework.Applet;
import javacard.framework.ISO7816;
import javacard.framework.ISOException;
import javacard.framework.JCSystem;
import javacard.framework.Util;
import javacard.security.AESKey;
import javacard.security.KeyBuilder;
import javacard.security.KeyPair;
import javacard.security.RSAPrivateKey;
import javacard.security.RSAPublicKey;
import javacard.security.RandomData;
import javacard.security.Signature;
import javacardx.apdu.ExtendedLength;
import javacardx.crypto.Cipher;

public class ParkCard extends Applet implements ExtendedLength {
    public static final byte NUMBER_RETRY = 3;
    public static final byte ROLE_ADMIN = (byte) 0x01;
    public static final short SW_PIN_SAME_AS_OLD = (short) 0x6A80;

    // Khóa đối xứng 16 byte ("KeyBaoMatPin2026") bảo vệ PIN và System Secret trên đường truyền APDU
    private static final byte[] TRANSPORT_KEY_DATA = {
        (byte) 0x4B, (byte) 0x65, (byte) 0x79, (byte) 0x42, (byte) 0x61, (byte) 0x6F, (byte) 0x4D, (byte) 0x61,
        (byte) 0x74, (byte) 0x50, (byte) 0x69, (byte) 0x6E, (byte) 0x32, (byte) 0x30, (byte) 0x32, (byte) 0x36
    };

    private PIN systemSecret;
    private boolean isSecretValidated;

    private PBKDF2 pbkdf2Engine;

    static final byte INS_VERIFY_PIN = (byte) 0x00;
    static final byte INS_CREATE_PIN = (byte) 0x01;
    static final byte INS_CREATE_INFO = (byte) 0x02;
    static final byte INS_ADMIN_UPDATE_PIN = (byte) 0x03;
    static final byte INS_UPDATE_INFO = (byte) 0x04;
    static final byte INS_GET_INFO = (byte) 0x05;
    static final byte INS_SET_BALANCE_BACKEND_SIGNED = (byte) 0x06;
    static final byte INS_GET_MONEY = (byte) 0x07;
    static final byte INS_UPDATE_EXPIRED = (byte) 0x08;
    static final byte INS_RESET_PIN = (byte) 0x09;
    static final byte INS_VERIFY_SECRET = (byte) 0x0A;

    static final byte INS_UPDATE_AVATAR = (byte) 0x10;
    static final byte INS_GET_AVATAR = (byte) 0x11;
    static final byte INS_SIGN_WITH_CARD_KEY = (byte) 0x12;
    static final byte INS_SET_BACKEND_PUBLIC_KEY = (byte) 0x16;
    static final byte INS_GET_CITIZEN_ID = (byte) 0x17;
    static final byte INS_GET_DB_ID = (byte) 0x18;

    static final byte INS_ENTRY_GATE = (byte) 0x20;
    static final byte INS_EXIT_GATE = (byte) 0x21;
    static final byte INS_GET_ENTRY_STATE = (byte) 0x22;
    static final byte INS_GET_BASIC_IDENTITY = (byte) 0x23;
    static final byte INS_GET_PIN_TRIES = (byte) 0x24;
    static final byte INS_USER_CHANGE_PIN = (byte) 0x25;
    static final byte INS_SET_BALANCE_IN_SESSION = (byte) 0x26;
    static final byte INS_CHECK_EMPTY = (byte) 0x27;
    static final byte INS_GET_EXPIRY_DATE = (byte) 0x30;

    public static final short MAX_SIZE_AVATAR = (short) 8192;
    public static final short ENCRYPTED_INFO_SIZE = (short) 48;

    private PIN pin;
    private CardModel cardModel;

    private AESKey masterKeyObj;
    private AESKey wrappingKeyObj;
    private AESKey transportKeyObj;
    private RandomData rng;

    private byte[] masterKeyRAM;
    private byte[] encryptedMasterKey_User;
    private byte[] encryptedMasterKey_Admin;

    // Số mũ bí mật (private exponent 128 byte) của khóa RSA-1024 trên thẻ, lưu ở dạng mã hóa AES-ECB bằng Master Key
    private byte[] encryptedCardPrivKeyExp;

    private final Cipher aesCbcCipher;
    private final Cipher aesEcbCipher;

    private final byte[] temporary;
    private final byte[] cipherBuffer;
    private final byte[] iv;

    // Hai chiều RSA tách biệt:
    // 1) Backend -> Thẻ: cachedBackendPubKey (RSA-512) + backendRsaVerifier xác thực lệnh quản trị từ Backend
    // 2) Thẻ -> Backend: cardPrivateKey / cardPublicKey (RSA-1024) + cardRsaSigner ký thách thức từ thẻ
    private RSAPublicKey cachedBackendPubKey = null;
    private Signature backendRsaVerifier = null;
    private Signature cardRsaSigner;
    private final byte[] cardSignatureOutBuf;
    private RSAPrivateKey cardPrivateKey;
    private RSAPublicKey cardPublicKey;
    private final byte[] tempMessage;
    private final byte[] backendSignatureBuf;
    private final byte[] tempPinData;

    public ParkCard() {
        pbkdf2Engine = new PBKDF2();

        rng = RandomData.getInstance(RandomData.ALG_SECURE_RANDOM);
        masterKeyObj = (AESKey) KeyBuilder.buildKey(KeyBuilder.TYPE_AES, (short) 128, false);
        wrappingKeyObj = (AESKey) KeyBuilder.buildKey(KeyBuilder.TYPE_AES, (short) 128, false);

        transportKeyObj = (AESKey) KeyBuilder.buildKey(KeyBuilder.TYPE_AES, (short) 128, false);
        transportKeyObj.setKey(TRANSPORT_KEY_DATA, (short) 0);

        aesCbcCipher = Cipher.getInstance(Cipher.ALG_AES_BLOCK_128_CBC_NOPAD, false);
        aesEcbCipher = Cipher.getInstance(Cipher.ALG_AES_BLOCK_128_ECB_NOPAD, false);

        masterKeyRAM = JCSystem.makeTransientByteArray((short) 16, JCSystem.CLEAR_ON_RESET);
        encryptedMasterKey_User = new byte[16];
        encryptedMasterKey_Admin = new byte[16];
        encryptedCardPrivKeyExp = new byte[128];

        temporary = JCSystem.makeTransientByteArray((short) 64, JCSystem.CLEAR_ON_RESET);
        cipherBuffer = JCSystem.makeTransientByteArray((short) 64, JCSystem.CLEAR_ON_RESET);

        iv = new byte[16];
        Util.arrayFillNonAtomic(iv, (short) 0, (short) 16, (byte) 0x00);

        cardRsaSigner = Signature.getInstance(Signature.ALG_RSA_SHA_PKCS1, false);
        cardSignatureOutBuf = JCSystem.makeTransientByteArray((short) (KeyBuilder.LENGTH_RSA_1024 / 8), JCSystem.CLEAR_ON_RESET);
        tempMessage = JCSystem.makeTransientByteArray((short) 256, JCSystem.CLEAR_ON_RESET);
        backendSignatureBuf = JCSystem.makeTransientByteArray((short) 128, JCSystem.CLEAR_ON_RESET);
        tempPinData = JCSystem.makeTransientByteArray((short) 32, JCSystem.CLEAR_ON_RESET);

        isSecretValidated = false;
    }

    public static void install(byte[] bArray, short bOffset, byte bLength) {
        new ParkCard().register(bArray, (short) (bOffset + 1), bArray[bOffset]);
    }

    public void deselect() {
        if (pin != null) pin.logout();
        if (systemSecret != null) systemSecret.logout();
        isSecretValidated = false;
        clearSession();
    }

    public void process(APDU apdu) {
        if (selectingApplet()) {
            if (pin != null) pin.logout();
            if (systemSecret != null) systemSecret.logout();
            isSecretValidated = false;
            clearSession();
            return;
        }

        byte[] buf = apdu.getBuffer();
        switch (buf[ISO7816.OFFSET_INS]) {
            case INS_VERIFY_SECRET:
                verifySecret(apdu);
                break;
            case INS_CREATE_PIN:
                createPIN(apdu);
                break;
            case INS_VERIFY_PIN:
                verifyPIN(apdu);
                break;
            case INS_ADMIN_UPDATE_PIN:
                updatePinByAdmin(apdu);
                break;
            case INS_RESET_PIN:
                resetPIN(apdu);
                break;
            case INS_USER_CHANGE_PIN:
                changePinByUser(apdu);
                break;
            case INS_CREATE_INFO:
                createCard(apdu);
                break;
            case INS_GET_INFO:
                if ((pin == null || !pin.isValidated()) && !isSecretValidated) {
                    ISOException.throwIt(ISO7816.SW_SECURITY_STATUS_NOT_SATISFIED);
                }
                getCard(apdu);
                break;
            case INS_UPDATE_INFO:
                updateInfo(apdu);
                break;
            case INS_SET_BALANCE_BACKEND_SIGNED:
                setBalanceWithBackendSig(apdu);
                break;
            case INS_GET_MONEY:
                getMoney(apdu);
                break;
            case INS_UPDATE_EXPIRED:
                updateExpired(apdu);
                break;
            case INS_SET_BALANCE_IN_SESSION:
                setBalanceInSession(apdu);
                break;
            case INS_GET_AVATAR:
                getAvatar(apdu);
                break;
            case INS_UPDATE_AVATAR:
                updateAvatar(apdu);
                break;
            case INS_SIGN_WITH_CARD_KEY:
                signWithCardRsaKey(apdu);
                break;
            case INS_SET_BACKEND_PUBLIC_KEY:
                setBackendPublicKey(apdu);
                break;
            case INS_GET_CITIZEN_ID:
                getCitizenId(apdu);
                break;
            case INS_GET_DB_ID:
                getDbId(apdu);
                break;
            case INS_ENTRY_GATE:
                entryGate(apdu);
                break;
            case INS_EXIT_GATE:
                exitGate(apdu);
                break;
            case INS_GET_ENTRY_STATE:
                getEntryState(apdu);
                break;
            case INS_GET_BASIC_IDENTITY:
                getBasicIdentity(apdu);
                break;
            case INS_GET_PIN_TRIES:
                getPinTries(apdu);
                break;
            case INS_CHECK_EMPTY:
                checkEmpty(apdu);
                break;
            case INS_GET_EXPIRY_DATE:
                getExpiryDate(apdu);
                break;
            default:
                ISOException.throwIt(ISO7816.SW_INS_NOT_SUPPORTED);
        }
    }

    // Giải mã khối 16 byte bảo vệ bằng Transport Key (AES-128-ECB) gửi xuống qua APDU.
    // Định dạng sau giải mã: [realLen (1 byte)][dữ liệu PIN hoặc System Secret][padding...]
    private short decryptTransportData(byte[] input, short inputOff, byte[] output, short outputOff) {
        aesEcbCipher.init(transportKeyObj, Cipher.MODE_DECRYPT);
        aesEcbCipher.doFinal(input, inputOff, (short) 16, temporary, (short) 0);

        short realLen = (short) (temporary[0] & 0xFF);
        if (realLen <= 0 || realLen > 15) {
            Util.arrayFillNonAtomic(temporary, (short) 0, (short) 16, (byte) 0x00);
            ISOException.throwIt(ISO7816.SW_DATA_INVALID);
        }

        Util.arrayCopy(temporary, (short) 1, output, outputOff, realLen);
        Util.arrayFillNonAtomic(temporary, (short) 0, (short) 16, (byte) 0x00);
        return realLen;
    }

    private void checkEmpty(APDU apdu) {
        byte[] buf = apdu.getBuffer();
        buf[0] = (cardModel == null) ? (byte) 0x01 : (byte) 0x00;
        apdu.setOutgoingAndSend((short) 0, (short) 1);
    }

    // Đọc trường hạn vé tháng bản rõ lưu trên thẻ (INS 0x30)
    private void getExpiryDate(APDU apdu) throws ISOException {
        if (cardModel == null) {
            ISOException.throwIt(ISO7816.SW_CONDITIONS_NOT_SATISFIED);
        }
        byte[] buf = apdu.getBuffer();
        byte[] expiredData = cardModel.getExpired();
        short length = (short) expiredData.length;

        if (length > 0) {
            Util.arrayCopyNonAtomic(expiredData, (short) 0, buf, (short) 0, length);
        } else {
            buf[0] = (byte) ' ';
            length = 1;
        }

        apdu.setOutgoingAndSend((short) 0, length);
    }

    // Xác thực System Secret (16 byte mã hóa Transport Key) và mở khóa Master Key từ khe Admin (Slot 2)
    private void verifySecret(APDU apdu) {
        byte[] buffer = apdu.getBuffer();
        short byteRead = apdu.setIncomingAndReceive();

        if (byteRead != 16) ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
        if (systemSecret == null) ISOException.throwIt(ISO7816.SW_CONDITIONS_NOT_SATISFIED);

        try {
            short secretLen = decryptTransportData(buffer, ISO7816.OFFSET_CDATA, tempPinData, (short) 0);
            if (!systemSecret.match(tempPinData, (short) 0, secretLen)) {
                ISOException.throwIt(ISO7816.SW_SECURITY_STATUS_NOT_SATISFIED);
            }
        } finally {
            Util.arrayFillNonAtomic(tempPinData, (short) 0, (short) 32, (byte) 0x00);
        }

        isSecretValidated = true;

        try {
            restoreMasterKeyFromSlot(systemSecret.getKEK(), encryptedMasterKey_Admin);
        } catch (Exception e) {
            isSecretValidated = false;
            ISOException.throwIt(ISO7816.SW_DATA_INVALID);
        }
    }

    // Khởi tạo đồng thời User PIN, System Secret và sinh Master Key bọc vào 2 khe KEK (User & Admin)
    private void createPIN(APDU apdu) {
        if (cardModel != null) ISOException.throwIt(ISO7816.SW_CONDITIONS_NOT_SATISFIED);
        byte[] buf = apdu.getBuffer();
        short lenReceived = apdu.setIncomingAndReceive();

        // Dữ liệu gồm 2 khối 16 byte: [Encrypted User PIN (16B)][Encrypted System Secret (16B)]
        if (lenReceived != 32) ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
        short offset = ISO7816.OFFSET_CDATA;

        try {
            short pinLen = decryptTransportData(buf, offset, tempPinData, (short) 0);
            offset += 16;

            if (pinLen > 32 || pinLen <= 0) ISOException.throwIt(ISO7816.SW_DATA_INVALID);
            pin = new PIN(tempPinData, (short) 0, pinLen, NUMBER_RETRY, pbkdf2Engine);

            short secretLen = decryptTransportData(buf, offset, tempPinData, (short) 0);

            if (secretLen > 16 || secretLen <= 0) ISOException.throwIt(ISO7816.SW_DATA_INVALID);
            systemSecret = new PIN(tempPinData, (short) 0, secretLen, NUMBER_RETRY, pbkdf2Engine);

            generateAndBackupMasterKey(pin.getKEK());
        } finally {
            Util.arrayFillNonAtomic(tempPinData, (short) 0, (short) 32, (byte) 0x00);
        }
    }

    // Người dùng tự đổi mã PIN trong phiên đã mở khóa Master Key (INS 0x25, không qua chữ ký Backend)
    private void changePinByUser(APDU apdu) throws ISOException {
        byte[] buf = apdu.getBuffer();
        short lc = apdu.setIncomingAndReceive();

        if (lc != 16) ISOException.throwIt(ISO7816.SW_DATA_INVALID);
        if (pin == null || !masterKeyObj.isInitialized()) {
            ISOException.throwIt(ISO7816.SW_CONDITIONS_NOT_SATISFIED);
        }

        try {
            short newPinLen = decryptTransportData(buf, ISO7816.OFFSET_CDATA, tempPinData, (short) 0);

            if (pin.check(tempPinData, (short) 0, newPinLen)) {
                ISOException.throwIt(SW_PIN_SAME_AS_OLD);
            }

            pin.update(tempPinData, (short) 0, newPinLen);
            saveMasterKeyToSlot(pin.getKEK(), encryptedMasterKey_User);
        } finally {
            Util.arrayFillNonAtomic(tempPinData, (short) 0, (short) 32, (byte) 0x00);
        }
    }

    // Sinh Master Key AES-128 ngẫu nhiên, nạp vào phiên RAM và bọc lưu vào 2 khe EEPROM (User & Admin)
    private void generateAndBackupMasterKey(byte[] userKek) {
        rng.generateData(masterKeyRAM, (short) 0, (short) 16);
        masterKeyObj.setKey(masterKeyRAM, (short) 0);

        saveMasterKeyToSlot(userKek, encryptedMasterKey_User);
        saveMasterKeyToSlot(systemSecret.getKEK(), encryptedMasterKey_Admin);
    }

    // Bọc Master Key 16 byte bằng khóa KEK (AES-128-ECB) lưu vào khe EEPROM
    private void saveMasterKeyToSlot(byte[] keyBytes, byte[] destBuffer) {
        wrappingKeyObj.setKey(keyBytes, (short) 0);
        aesEcbCipher.init(wrappingKeyObj, Cipher.MODE_ENCRYPT);
        aesEcbCipher.doFinal(masterKeyRAM, (short) 0, (short) 16, destBuffer, (short) 0);
    }

    // Giải mã Master Key 16 byte từ khe EEPROM bằng khóa KEK và nạp vào đối tượng khóa phiên
    private void restoreMasterKeyFromSlot(byte[] keyBytes, byte[] srcBuffer) {
        wrappingKeyObj.setKey(keyBytes, (short) 0);
        aesEcbCipher.init(wrappingKeyObj, Cipher.MODE_DECRYPT);
        aesEcbCipher.doFinal(srcBuffer, (short) 0, (short) 16, masterKeyRAM, (short) 0);
        masterKeyObj.setKey(masterKeyRAM, (short) 0);
    }

    // Xóa toàn bộ dữ liệu nhạy cảm trên RAM khi kết thúc phiên (select/deselect)
    private void clearSession() {
        Util.arrayFillNonAtomic(masterKeyRAM, (short) 0, (short) 16, (byte) 0x00);
        Util.arrayFillNonAtomic(temporary, (short) 0, (short) 64, (byte) 0x00);
        Util.arrayFillNonAtomic(tempPinData, (short) 0, (short) 32, (byte) 0x00);
        Util.arrayFillNonAtomic(tempMessage, (short) 0, (short) 256, (byte) 0x00);
        masterKeyObj.clearKey();
        wrappingKeyObj.clearKey();
    }

    // Mã hóa trường dữ liệu (tối đa 32 byte, đệm 0x00) bằng AES-128-CBC với IV ngẫu nhiên 16 byte -> xuất 48 byte
    private void encryptFieldCbc(byte[] input, short inOff, short len, byte[] output, short outOff) {
        if (!masterKeyObj.isInitialized()) ISOException.throwIt(ISO7816.SW_CONDITIONS_NOT_SATISFIED);
        if (len > 32) ISOException.throwIt(ISO7816.SW_DATA_INVALID);

        rng.generateData(iv, (short) 0, (short) 16);
        Util.arrayCopyNonAtomic(iv, (short) 0, output, outOff, (short) 16);

        Util.arrayFillNonAtomic(cipherBuffer, (short) 0, (short) 32, (byte) 0x00);
        Util.arrayCopyNonAtomic(input, inOff, cipherBuffer, (short) 0, len);

        aesCbcCipher.init(masterKeyObj, Cipher.MODE_ENCRYPT, iv, (short) 0, (short) 16);
        aesCbcCipher.doFinal(cipherBuffer, (short) 0, (short) 32, output, (short) (outOff + 16));
    }

    // Giải mã trường 48 byte [IV(16) + Ciphertext(32)] bằng AES-128-CBC và cắt bỏ byte đệm 0x00 ở cuối
    private short decryptFieldCbc(byte[] input, byte[] output, short outOffset) {
        if (!masterKeyObj.isInitialized()) return 0;

        Util.arrayCopyNonAtomic(input, (short) 0, iv, (short) 0, (short) 16);
        Util.arrayCopyNonAtomic(input, (short) 16, cipherBuffer, (short) 0, (short) 32);

        aesCbcCipher.init(masterKeyObj, Cipher.MODE_DECRYPT, iv, (short) 0, (short) 16);
        aesCbcCipher.doFinal(cipherBuffer, (short) 0, (short) 32, output, outOffset);

        short pointer = (short) (outOffset + 31);
        while (pointer >= outOffset && output[pointer] == (byte) 0x00) {
            pointer--;
        }
        if (pointer < outOffset) return 0;
        return (short) (pointer - outOffset + 1);
    }

    // Giải mã dữ liệu bằng Master Key ở chế độ AES-128-ECB (dùng khi đọc các khối ảnh Avatar)
    private void decryptWithMasterKeyEcb(byte[] input, short inOff, short len, byte[] output, short outOff) {
        if (!masterKeyObj.isInitialized()) return;
        aesEcbCipher.init(masterKeyObj, Cipher.MODE_DECRYPT);
        aesEcbCipher.doFinal(input, inOff, len, output, outOff);
    }

    // Khởi tạo hồ sơ thẻ theo chuỗi [len][data]..., sinh cặp khóa RSA-1024 của thẻ và trả về khóa công khai
    private void createCard(APDU apdu) throws ISOException {
        if (cardModel != null || !masterKeyObj.isInitialized()) {
            ISOException.throwIt(ISO7816.SW_CONDITIONS_NOT_SATISFIED);
        }

        byte[] buf = apdu.getBuffer();
        apdu.setIncomingAndReceive();

        JCSystem.beginTransaction();
        cardModel = new CardModel();

        short offset = ISO7816.OFFSET_CDATA;
        short length;

        length = (short) (buf[offset] & 0xFF);
        cardModel.setId(buf, (short) (offset + 1), length);
        offset += (short) (length + 1);

        length = (short) (buf[offset] & 0xFF);
        encryptFieldCbc(buf, (short) (offset + 1), length, temporary, (short) 0);
        cardModel.setIdCard(temporary, (short) 0, ENCRYPTED_INFO_SIZE);
        offset += (short) (length + 1);

        length = (short) (buf[offset] & 0xFF);
        encryptFieldCbc(buf, (short) (offset + 1), length, temporary, (short) 0);
        cardModel.setFullName(temporary, (short) 0, ENCRYPTED_INFO_SIZE);
        offset += (short) (length + 1);

        length = (short) (buf[offset] & 0xFF);
        encryptFieldCbc(buf, (short) (offset + 1), length, temporary, (short) 0);
        cardModel.setDateOfBirth(temporary, (short) 0, ENCRYPTED_INFO_SIZE);
        offset += (short) (length + 1);

        length = (short) (buf[offset] & 0xFF);
        encryptFieldCbc(buf, (short) (offset + 1), length, temporary, (short) 0);
        cardModel.setAddress(temporary, (short) 0, ENCRYPTED_INFO_SIZE);
        offset += (short) (length + 1);

        length = (short) (buf[offset] & 0xFF);
        encryptFieldCbc(buf, (short) (offset + 1), length, temporary, (short) 0);
        cardModel.setPhoneNumber(temporary, (short) 0, ENCRYPTED_INFO_SIZE);

        // Khởi tạo số dư ban đầu = "0" và hạn vé tháng = "-"
        tempPinData[0] = (byte) '0';
        encryptFieldCbc(tempPinData, (short) 0, (short) 1, temporary, (short) 0);
        cardModel.setMoney(temporary, (short) 0, ENCRYPTED_INFO_SIZE);
        Util.arrayFillNonAtomic(tempPinData, (short) 0, (short) 32, (byte) 0x00);

        Util.arrayFillNonAtomic(temporary, (short) 0, (short) 64, (byte) 0x00);
        temporary[0] = (byte) '-';
        cardModel.setExpired(temporary, (short) 0, (short) 1);

        JCSystem.commitTransaction();

        // Sinh cặp khóa RSA-1024 riêng của thẻ; mã hóa private exponent bằng Master Key (AES-ECB)
        KeyPair keyPair = generateCardRsaKeyPair();
        cardPrivateKey = (RSAPrivateKey) keyPair.getPrivate();
        cardPublicKey = (RSAPublicKey) keyPair.getPublic();

        short expLen = cardPrivateKey.getExponent(tempMessage, (short) 0);
        aesEcbCipher.init(masterKeyObj, Cipher.MODE_ENCRYPT);
        aesEcbCipher.doFinal(tempMessage, (short) 0, expLen, encryptedCardPrivKeyExp, (short) 0);

        cardPrivateKey.clearKey();
        Util.arrayFillNonAtomic(tempMessage, (short) 0, (short) 256, (byte) 0x00);

        short pubKeyLen = serializeCardPublicKey(cardPublicKey, buf, (short) 0);
        apdu.setOutgoingAndSend((short) 0, pubKeyLen);
    }

    private void updateInfo(APDU apdu) throws ISOException {
        byte[] buf = apdu.getBuffer();
        short lc = apdu.setIncomingAndReceive();
        if (!verifyBackendAdminCommand(buf, ISO7816.OFFSET_CDATA, lc)) {
            ISOException.throwIt(ISO7816.SW_SECURITY_STATUS_NOT_SATISFIED);
        }
        applyInfoFromBuffer(buf, ISO7816.OFFSET_CDATA);
    }

    // Bỏ qua phần header chữ ký Backend ở đầu buffer và mã hóa lại 4 trường thông tin cá nhân
    private void applyInfoFromBuffer(byte[] buffer, short startOffset) {
        short offset = startOffset;
        short msgLen = Util.getShort(buffer, offset);
        offset += (short) (2 + msgLen);
        short sigLen = Util.getShort(buffer, offset);
        offset += (short) (2 + sigLen);
        short length;

        length = (short) (buffer[offset++] & 0xFF);
        encryptFieldCbc(buffer, offset, length, temporary, (short) 0);
        cardModel.setFullName(temporary, (short) 0, ENCRYPTED_INFO_SIZE);
        offset += length;

        length = (short) (buffer[offset++] & 0xFF);
        encryptFieldCbc(buffer, offset, length, temporary, (short) 0);
        cardModel.setDateOfBirth(temporary, (short) 0, ENCRYPTED_INFO_SIZE);
        offset += length;

        length = (short) (buffer[offset++] & 0xFF);
        encryptFieldCbc(buffer, offset, length, temporary, (short) 0);
        cardModel.setAddress(temporary, (short) 0, ENCRYPTED_INFO_SIZE);
        offset += length;

        length = (short) (buffer[offset++] & 0xFF);
        encryptFieldCbc(buffer, offset, length, temporary, (short) 0);
        cardModel.setPhoneNumber(temporary, (short) 0, ENCRYPTED_INFO_SIZE);
    }

    // Ghi số dư mới có kèm chữ ký RSA-512 ủy quyền từ Backend (INS 0x06: nạp tiền tại quầy / ZaloPay)
    private void setBalanceWithBackendSig(APDU apdu) throws ISOException {
        if (cardModel == null) ISOException.throwIt(ISO7816.SW_CONDITIONS_NOT_SATISFIED);
        byte[] buf = apdu.getBuffer();
        short lc = apdu.setIncomingAndReceive();
        if (!verifyBackendAdminCommand(buf, ISO7816.OFFSET_CDATA, lc)) {
            ISOException.throwIt(ISO7816.SW_SECURITY_STATUS_NOT_SATISFIED);
        }
        short offset = ISO7816.OFFSET_CDATA;
        short msgLen = Util.getShort(buf, offset);
        offset += (short) (2 + msgLen);
        short sigLen = Util.getShort(buf, offset);
        offset += (short) (2 + sigLen);
        short moneyLen = (short) (lc - (offset - ISO7816.OFFSET_CDATA));
        if (moneyLen <= 0 || moneyLen > 32) ISOException.throwIt(ISO7816.SW_DATA_INVALID);

        encryptFieldCbc(buf, offset, moneyLen, temporary, (short) 0);
        cardModel.setMoney(temporary, (short) 0, ENCRYPTED_INFO_SIZE);
    }

    // Ghi số dư mới trực tiếp trong phiên đã mở khóa Master Key (INS 0x26: trừ tiền vé tháng / trò chơi)
    private void setBalanceInSession(APDU apdu) throws ISOException {
        if (cardModel == null || !masterKeyObj.isInitialized()) {
            ISOException.throwIt(ISO7816.SW_CONDITIONS_NOT_SATISFIED);
        }
        byte[] buf = apdu.getBuffer();
        short lc = apdu.setIncomingAndReceive();
        if (lc <= 0 || lc > 32) ISOException.throwIt(ISO7816.SW_DATA_INVALID);

        encryptFieldCbc(buf, ISO7816.OFFSET_CDATA, lc, temporary, (short) 0);
        cardModel.setMoney(temporary, (short) 0, ENCRYPTED_INFO_SIZE);
    }

    // Cập nhật chuỗi hạn vé tháng bản rõ trong phiên đã mở khóa Master Key (INS 0x08)
    private void updateExpired(APDU apdu) throws ISOException {
        if (cardModel == null || !masterKeyObj.isInitialized()) {
            ISOException.throwIt(ISO7816.SW_CONDITIONS_NOT_SATISFIED);
        }
        byte[] buf = apdu.getBuffer();
        short lc = apdu.setIncomingAndReceive();
        if (lc <= 0 || lc > ENCRYPTED_INFO_SIZE) ISOException.throwIt(ISO7816.SW_DATA_INVALID);
        cardModel.setExpired(buf, ISO7816.OFFSET_CDATA, lc);
    }

    private void updateAvatar(APDU apdu) {
        if (cardModel == null || !masterKeyObj.isInitialized()) {
            ISOException.throwIt(ISO7816.SW_CONDITIONS_NOT_SATISFIED);
        }
        byte[] buf = apdu.getBuffer();
        short length = apdu.setIncomingAndReceive();
        short chunkOffset = Util.makeShort((byte) (buf[ISO7816.OFFSET_P1] & 0xFF), (byte) (buf[ISO7816.OFFSET_P2] & 0xFF));
        if (length == 0) return;
        if (chunkOffset == 0) {
            cardModel.getAvatar().clear();
        }

        short numBlocks = (short) ((length + 15) / 16);
        short encryptedLength = (short) (numBlocks * 16);

        if (chunkOffset < 0 || chunkOffset > MAX_SIZE_AVATAR || (short) (chunkOffset + encryptedLength) > MAX_SIZE_AVATAR) {
            ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
        }

        byte[] avatarData = cardModel.getAvatar().getData();
        short srcPos = ISO7816.OFFSET_CDATA;
        short dstPos = chunkOffset;
        short remaining = length;

        aesEcbCipher.init(masterKeyObj, Cipher.MODE_ENCRYPT);
        // Mã hóa từng khối 16 byte ảnh Avatar bằng AES-128-ECB (khối cuối đệm 0x00)
        for (short i = 0; i < numBlocks; i++) {
            Util.arrayFillNonAtomic(temporary, (short) 0, (short) 16, (byte) 0x00);

            short bytesToCopy = (remaining > 16) ? (short) 16 : remaining;
            Util.arrayCopy(buf, srcPos, temporary, (short) 0, bytesToCopy);

            aesEcbCipher.doFinal(temporary, (short) 0, (short) 16, avatarData, dstPos);

            srcPos += bytesToCopy;
            dstPos += 16;
            remaining -= bytesToCopy;
        }

        short newEnd = (short) (chunkOffset + encryptedLength);
        if (newEnd > cardModel.getAvatar().getSize()) {
            cardModel.getAvatar().setSize(newEnd);
        }
    }

    private void getAvatar(APDU apdu) {
        if (cardModel == null || cardModel.getAvatar() == null || !masterKeyObj.isInitialized()) {
            ISOException.throwIt(ISO7816.SW_CONDITIONS_NOT_SATISFIED);
        }

        byte[] encryptedData = cardModel.getAvatar().getData();
        short encryptedSize = cardModel.getAvatar().getSize();
        if (encryptedSize == 0) {
            apdu.setOutgoingAndSend((short) 0, (short) 0);
            return;
        }

        short numBlocks = (short) (encryptedSize / 16);
        if (numBlocks == 0) {
            apdu.setOutgoingAndSend((short) 0, (short) 0);
            return;
        }

        // Giải mã khối cuối để xác định số byte đệm 0x00 cần loại bỏ
        decryptWithMasterKeyEcb(encryptedData, (short) ((numBlocks - 1) * 16), (short) 16, temporary, (short) 0);

        short paddingCount = 0;
        for (short i = 15; i >= 0; i--) {
            if (temporary[i] == 0) paddingCount++;
            else break;
        }
        short actualSize = (short) (encryptedSize - paddingCount);

        apdu.setOutgoing();
        apdu.setOutgoingLength(actualSize);

        byte[] buf = apdu.getBuffer();
        short srcOffset = 0;
        short totalSent = 0;
        short bufOffset = 0;

        for (short i = 0; i < numBlocks; i++) {
            decryptWithMasterKeyEcb(encryptedData, srcOffset, (short) 16, temporary, (short) 0);

            short remaining = (short) (actualSize - totalSent);
            short bytesToCopy = remaining > 16 ? (short) 16 : remaining;

            Util.arrayCopy(temporary, (short) 0, buf, bufOffset, bytesToCopy);

            bufOffset += bytesToCopy;
            totalSent += bytesToCopy;
            srcOffset += 16;

            if (bufOffset >= 200 || totalSent >= actualSize) {
                apdu.sendBytesLong(buf, (short) 0, bufOffset);
                bufOffset = 0;
            }
            if (totalSent >= actualSize) break;
        }
    }

    private void getCard(APDU apdu) throws ISOException {
        if (cardModel == null || !masterKeyObj.isInitialized()) {
            ISOException.throwIt(ISO7816.SW_CONDITIONS_NOT_SATISFIED);
        }
        byte[] buf = apdu.getBuffer();
        short offset = 0;

        buf[offset] = (byte) decryptFieldCbc(cardModel.getIdCard(), buf, (short) (offset + 1));
        offset += (short) ((buf[offset] & 0xFF) + 1);
        buf[offset] = (byte) decryptFieldCbc(cardModel.getFullName(), buf, (short) (offset + 1));
        offset += (short) ((buf[offset] & 0xFF) + 1);
        buf[offset] = (byte) decryptFieldCbc(cardModel.getDateOfBirth(), buf, (short) (offset + 1));
        offset += (short) ((buf[offset] & 0xFF) + 1);
        buf[offset] = (byte) decryptFieldCbc(cardModel.getAddress(), buf, (short) (offset + 1));
        offset += (short) ((buf[offset] & 0xFF) + 1);
        buf[offset] = (byte) decryptFieldCbc(cardModel.getPhoneNumber(), buf, (short) (offset + 1));
        offset += (short) ((buf[offset] & 0xFF) + 1);
        buf[offset] = (byte) decryptFieldCbc(cardModel.getMoney(), buf, (short) (offset + 1));
        offset += (short) ((buf[offset] & 0xFF) + 1);

        byte[] expiredData = cardModel.getExpired();
        short expiredLen = (short) expiredData.length;

        buf[offset] = (byte) expiredLen;
        if (expiredLen > 0) {
            Util.arrayCopyNonAtomic(expiredData, (short) 0, buf, (short) (offset + 1), expiredLen);
        }
        apdu.setOutgoingAndSend((short) 0, (short) (offset + expiredLen + 1));
    }

    private void getMoney(APDU apdu) throws ISOException {
        if (cardModel == null || !masterKeyObj.isInitialized()) {
            ISOException.throwIt(ISO7816.SW_CONDITIONS_NOT_SATISFIED);
        }
        byte[] buf = apdu.getBuffer();
        short length = decryptFieldCbc(cardModel.getMoney(), buf, (short) 0);
        apdu.setOutgoingAndSend((short) 0, length);
    }

    private void verifyPIN(APDU apdu) {
        byte[] buf = apdu.getBuffer();
        short dataLen = apdu.setIncomingAndReceive();
        byte offset = ISO7816.OFFSET_CDATA;

        if (pin == null) ISOException.throwIt(ISO7816.SW_COMMAND_NOT_ALLOWED);
        if (dataLen != 16) ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);

        boolean matched;
        try {
            short pinLen = decryptTransportData(buf, offset, tempPinData, (short) 0);
            matched = pin.match(tempPinData, (short) 0, pinLen);
        } finally {
            Util.arrayFillNonAtomic(tempPinData, (short) 0, (short) 32, (byte) 0x00);
        }

        if (matched) {
            try {
                restoreMasterKeyFromSlot(pin.getKEK(), encryptedMasterKey_User);
            } catch (Exception e) {
                ISOException.throwIt(ISO7816.SW_DATA_INVALID);
            }
            return;
        }
        buf[ISO7816.OFFSET_CDATA] = pin.getTriesRemaining();
        apdu.setOutgoingAndSend(ISO7816.OFFSET_CDATA, (short) 1);
        ISOException.throwIt(ISO7816.SW_WRONG_DATA);
    }

    // Quản trị viên đặt lại PIN mới có kèm chữ ký RSA-512 ủy quyền từ Backend (INS 0x03)
    private void updatePinByAdmin(APDU apdu) throws ISOException {
        if (pin == null || !masterKeyObj.isInitialized()) {
            ISOException.throwIt(ISO7816.SW_CONDITIONS_NOT_SATISFIED);
        }
        byte[] buf = apdu.getBuffer();
        short lc = apdu.setIncomingAndReceive();
        if (!verifyBackendAdminCommand(buf, ISO7816.OFFSET_CDATA, lc)) {
            ISOException.throwIt(ISO7816.SW_SECURITY_STATUS_NOT_SATISFIED);
        }

        short offset = ISO7816.OFFSET_CDATA;
        short msgLen = Util.getShort(buf, offset);
        offset += (short) (2 + msgLen);
        short sigLen = Util.getShort(buf, offset);
        offset += (short) (2 + sigLen);

        try {
            short pinLen = decryptTransportData(buf, offset, tempPinData, (short) 0);
            pin.update(tempPinData, (short) 0, pinLen);
            saveMasterKeyToSlot(pin.getKEK(), encryptedMasterKey_User);
        } finally {
            Util.arrayFillNonAtomic(tempPinData, (short) 0, (short) 32, (byte) 0x00);
        }
    }

    // Khôi phục số lượt thử PIN về tối đa khi có chữ ký RSA-512 ủy quyền từ Backend (INS 0x09)
    private void resetPIN(APDU apdu) throws ISOException {
        if (pin == null) ISOException.throwIt(ISO7816.SW_CONDITIONS_NOT_SATISFIED);
        byte[] buf = apdu.getBuffer();
        short lc = apdu.setIncomingAndReceive();
        if (!verifyBackendAdminCommand(buf, ISO7816.OFFSET_CDATA, lc)) {
            ISOException.throwIt(ISO7816.SW_SECURITY_STATUS_NOT_SATISFIED);
        }
        pin.resetPin();
    }

    private void getPinTries(APDU apdu) {
        if (pin == null) ISOException.throwIt(ISO7816.SW_COMMAND_NOT_ALLOWED);
        byte[] buf = apdu.getBuffer();
        buf[0] = pin.getTriesRemaining();
        apdu.setOutgoingAndSend((short) 0, (short) 1);
    }

    private void entryGate(APDU apdu) {
        if (cardModel == null || !masterKeyObj.isInitialized()) {
            ISOException.throwIt(ISO7816.SW_CONDITIONS_NOT_SATISFIED);
        }
        byte[] buf = apdu.getBuffer();
        short lc = apdu.setIncomingAndReceive();
        if (lc < 8) ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
        if (cardModel.getIsInside()) {
            buf[0] = 0;
            apdu.setOutgoingAndSend((short) 0, (short) 1);
            return;
        }
        cardModel.setEntryTime(buf, ISO7816.OFFSET_CDATA, (short) 8);
        cardModel.setIsInside(true);
        buf[0] = 1;
        apdu.setOutgoingAndSend((short) 0, (short) 1);
    }

    private void exitGate(APDU apdu) {
        if (cardModel == null || !masterKeyObj.isInitialized()) {
            ISOException.throwIt(ISO7816.SW_CONDITIONS_NOT_SATISFIED);
        }
        byte[] buf = apdu.getBuffer();
        if (!cardModel.getIsInside()) {
            buf[0] = 0;
            apdu.setOutgoingAndSend((short) 0, (short) 1);
            return;
        }
        byte[] time = cardModel.getEntryTime();
        buf[0] = 1;
        Util.arrayCopyNonAtomic(time, (short) 0, buf, (short) 1, (short) 8);
        cardModel.setIsInside(false);
        Util.arrayFillNonAtomic(time, (short) 0, (short) 8, (byte) 0);
        apdu.setOutgoingAndSend((short) 0, (short) 9);
    }

    private void getEntryState(APDU apdu) {
        if (cardModel == null) ISOException.throwIt(ISO7816.SW_COMMAND_NOT_ALLOWED);
        byte[] buf = apdu.getBuffer();
        buf[0] = cardModel.getIsInside() ? (byte) 1 : (byte) 0;
        Util.arrayCopyNonAtomic(cardModel.getEntryTime(), (short) 0, buf, (short) 1, (short) 8);
        apdu.setOutgoingAndSend((short) 0, (short) 9);
    }

    private void getDbId(APDU apdu) {
        if (cardModel == null) ISOException.throwIt(ISO7816.SW_COMMAND_NOT_ALLOWED);
        byte[] buf = apdu.getBuffer();
        byte[] id = cardModel.getId();
        Util.arrayCopyNonAtomic(id, (short) 0, buf, (short) 0, (short) id.length);
        apdu.setOutgoingAndSend((short) 0, (short) id.length);
    }

    // Giải mã và trả về số CCCD/CMND chủ thẻ (trường idCard, INS 0x17)
    private void getCitizenId(APDU apdu) {
        if (cardModel == null) ISOException.throwIt(ISO7816.SW_COMMAND_NOT_ALLOWED);
        byte[] buf = apdu.getBuffer();
        short len = decryptFieldCbc(cardModel.getIdCard(), buf, (short) 0);
        apdu.setOutgoingAndSend((short) 0, len);
    }

    private void setBackendPublicKey(APDU apdu) {
        if (cardModel == null || cardModel.getBackendPublicKeyLen() != 0) {
            ISOException.throwIt(ISO7816.SW_CONDITIONS_NOT_SATISFIED);
        }
        byte[] buf = apdu.getBuffer();
        short len = apdu.setIncomingAndReceive();
        if (len <= 0 || len > 200) ISOException.throwIt(ISO7816.SW_DATA_INVALID);
        cardModel.setBackendPublicKey(buf, ISO7816.OFFSET_CDATA, len);
        cachedBackendPubKey = null;
    }

    // Ký dữ liệu thách thức bằng khóa riêng RSA-1024 của thẻ (INS 0x12, chiều Thẻ -> Backend)
    private void signWithCardRsaKey(APDU apdu) {
        byte[] buf = apdu.getBuffer();
        short len = apdu.setIncomingAndReceive();

        if (cardModel == null || cardPublicKey == null || cardPrivateKey == null || !masterKeyObj.isInitialized()) {
            ISOException.throwIt(ISO7816.SW_CONDITIONS_NOT_SATISFIED);
        }

        short sigLen;
        try {
            // 1. Giải mã số mũ bí mật 128 byte của thẻ vào nửa đầu tempMessage [0..127]
            aesEcbCipher.init(masterKeyObj, Cipher.MODE_DECRYPT);
            aesEcbCipher.doFinal(encryptedCardPrivKeyExp, (short) 0, (short) 128, tempMessage, (short) 0);

            // 2. Lấy modulus RSA-1024 (128 byte) từ khóa công khai của thẻ vào nửa sau tempMessage [128..255]
            short modLen = cardPublicKey.getModulus(tempMessage, (short) 128);

            // 3. Tái tạo tạm thời khóa riêng RSA-1024 và thực hiện ký SHA1withRSA
            cardPrivateKey.setModulus(tempMessage, (short) 128, modLen);
            cardPrivateKey.setExponent(tempMessage, (short) 0, (short) 128);

            cardRsaSigner.init(cardPrivateKey, Signature.MODE_SIGN);
            sigLen = cardRsaSigner.sign(buf, ISO7816.OFFSET_CDATA, len, cardSignatureOutBuf, (short) 0);
        } finally {
            // 4. Luôn xóa khóa riêng và vùng nhớ tạm ngay sau khi ký
            cardPrivateKey.clearKey();
            Util.arrayFillNonAtomic(tempMessage, (short) 0, (short) 256, (byte) 0);
        }

        apdu.setOutgoing();
        apdu.setOutgoingLength(sigLen);
        apdu.sendBytesLong(cardSignatureOutBuf, (short) 0, sigLen);
    }

    // Trả về 3 trường định danh cơ bản [CCCD, họ tên, ngày sinh] theo định dạng [len][data] (INS 0x23).
    // Nếu phiên Master Key chưa mở khóa, decryptFieldCbc trả về độ dài 0 cho từng trường.
    private void getBasicIdentity(APDU apdu) {
        if (cardModel == null) ISOException.throwIt(ISO7816.SW_CONDITIONS_NOT_SATISFIED);
        byte[] buf = apdu.getBuffer();
        short offset = 0;
        offset = appendDecryptedField(cardModel.getIdCard(), buf, offset);
        offset = appendDecryptedField(cardModel.getFullName(), buf, offset);
        offset = appendDecryptedField(cardModel.getDateOfBirth(), buf, offset);
        apdu.setOutgoingAndSend((short) 0, offset);
    }

    // Giải mã trường AES-CBC 48 byte và ghi vào buffer đầu ra theo cấu trúc [1 byte độ dài][dữ liệu rõ]
    private short appendDecryptedField(byte[] encryptedField, byte[] buf, short offset) {
        if (encryptedField == null) {
            buf[offset++] = 0;
            return offset;
        }
        short len = decryptFieldCbc(encryptedField, buf, (short) (offset + 1));
        buf[offset] = (byte) len;
        return (short) (offset + 1 + len);
    }

    // Xác thực header ủy quyền lệnh quản trị do Backend ký (chiều Backend -> Thẻ).
    // Cấu trúc đầu buffer: [msgLen(2)][message][sigLen(2)][signature]
    private boolean verifyBackendAdminCommand(byte[] buf, short startOffset, short len) {
        short offset = startOffset;

        if ((short) (offset + 2 - startOffset) > len) return false;
        short messageLen = Util.getShort(buf, offset);
        offset += 2;

        if (messageLen <= 0 || messageLen > 256 || (short) (offset + messageLen - startOffset) > len) {
            return false;
        }

        Util.arrayFillNonAtomic(tempMessage, (short) 0, messageLen, (byte) 0);
        Util.arrayCopy(buf, offset, tempMessage, (short) 0, messageLen);
        offset += messageLen;

        if ((short) (offset + 2 - startOffset) > len) return false;
        short sigLen = Util.getShort(buf, offset);
        offset += 2;

        if (sigLen <= 0 || sigLen > 128 || (short) (offset + sigLen - startOffset) > len) {
            return false;
        }

        Util.arrayFillNonAtomic(backendSignatureBuf, (short) 0, sigLen, (byte) 0);
        Util.arrayCopy(buf, offset, backendSignatureBuf, (short) 0, sigLen);

        return verifyBackendRsaSignature(tempMessage, messageLen, backendSignatureBuf, sigLen)
               && hasAdminRoleFlag(tempMessage, messageLen);
    }

    // Xác thực chữ ký SHA1withRSA từ Backend bằng khóa công khai RSA-512 đã nạp vào thẻ (INS 0x16)
    private boolean verifyBackendRsaSignature(byte[] message, short messageLen, byte[] signatureData, short sigLen) {
        try {
            if (cachedBackendPubKey == null) {
                if (cardModel == null) return false;

                byte[] pubKeyBytes = cardModel.getBackendPublicKey();
                short pos = 0;

                // Định dạng khóa công khai Backend: [modLen(1)][modulus][expLen(1)][exponent]
                short modLen = (short) (pubKeyBytes[pos++] & 0xFF);

                cachedBackendPubKey = (RSAPublicKey) KeyBuilder.buildKey(
                    KeyBuilder.TYPE_RSA_PUBLIC,
                    KeyBuilder.LENGTH_RSA_512,
                    false
                );
                cachedBackendPubKey.setModulus(pubKeyBytes, pos, modLen);
                pos += modLen;

                short expLen = (short) (pubKeyBytes[pos++] & 0xFF);
                cachedBackendPubKey.setExponent(pubKeyBytes, pos, expLen);

                backendRsaVerifier = Signature.getInstance(Signature.ALG_RSA_SHA_PKCS1, false);
            }

            backendRsaVerifier.init(cachedBackendPubKey, Signature.MODE_VERIFY);
            return backendRsaVerifier.verify(message, (short) 0, messageLen, signatureData, (short) 0, sigLen);
        } catch (Exception e) {
            return false;
        }
    }

    // Kiểm tra cờ quyền quản trị (ROLE_ADMIN = 0x01) ở byte cuối của thông điệp được Backend ký
    private boolean hasAdminRoleFlag(byte[] message, short messageLen) {
        return messageLen >= 1 && message[(short) (messageLen - 1)] == ROLE_ADMIN;
    }

    // Sinh cặp khóa RSA 1024-bit định danh riêng của thẻ
    private KeyPair generateCardRsaKeyPair() {
        KeyPair keyPair = new KeyPair(KeyPair.ALG_RSA, KeyBuilder.LENGTH_RSA_1024);
        keyPair.genKeyPair();
        return keyPair;
    }

    // Đóng gói khóa công khai RSA-1024 của thẻ để gửi lên Backend: [expLen(2)][exponent][modLen(2)][modulus]
    private short serializeCardPublicKey(RSAPublicKey key, byte[] buffer, short offset) {
        short exponentLength = key.getExponent(buffer, (short) (offset + 2));
        short modulusLength = key.getModulus(buffer, (short) (offset + 2 + exponentLength + 2));

        Util.setShort(buffer, offset, exponentLength);
        Util.setShort(buffer, (short) (offset + 2 + exponentLength), modulusLength);

        return (short) (4 + exponentLength + modulusLength);
    }
}
