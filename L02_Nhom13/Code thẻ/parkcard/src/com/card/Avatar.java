package com.card;

import javacard.framework.Util;

public class Avatar {

    private final byte[] data;
    private short size = 0;

    public Avatar(short maxSize) {
        data = new byte[maxSize];
    }

    public byte[] getData() {
        return data;
    }

    public short getSize() {
        return size;
    }

    public void setSize(short newSize) {
        size = newSize;
    }

    public void clear() {
        Util.arrayFillNonAtomic(data, (short) 0, (short) data.length, (byte) 0x00);
        size = 0;
    }
}
