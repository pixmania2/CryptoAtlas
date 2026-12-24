package io.cryptoatlas.collector.config;

import java.math.BigInteger;
import java.util.Arrays;

/** Reads just enough of the DER encoding to find what kind of key a file holds. */
final class Der {

    private final byte[] data;
    private int position;
    private final int end;

    Der(byte[] data) {
        this(data, 0, data.length);
    }

    private Der(byte[] data, int from, int end) {
        this.data = data;
        this.position = from;
        this.end = end;
    }

    private record Value(int tag, int start, int from, int to) {
    }

    private Value next() {
        int start = position;
        if (start + 2 > end) {
            throw new IllegalArgumentException("Value runs past the end");
        }
        int tag = data[position++] & 0xFF;
        int length = data[position++] & 0xFF;
        if (length > 127) {
            int bytes = length & 0x7F;
            if (bytes > 4 || position + bytes > end) {
                throw new IllegalArgumentException("Bad length");
            }
            length = 0;
            for (int i = 0; i < bytes; i++) {
                length = length << 8 | data[position++] & 0xFF;
            }
        }
        if (length < 0 || length > end - position) {
            throw new IllegalArgumentException("Value runs past the end");
        }
        Value value = new Value(tag, start, position, position + length);
        position += length;
        return value;
    }

    private Value expect(int tag) {
        Value v = next();
        if (v.tag != tag) {
            throw new IllegalArgumentException("Expected tag " + tag + " but found " + v.tag);
        }
        return v;
    }

    Der sequence() {
        Value v = expect(0x30);
        return new Der(data, v.from, v.to);
    }

    Der skip() {
        next();
        return this;
    }

    /** The next value with its tag and length. */
    byte[] raw() {
        Value v = next();
        return Arrays.copyOfRange(data, v.start, v.to);
    }

    BigInteger integer() {
        Value v = expect(0x02);
        return new BigInteger(Arrays.copyOfRange(data, v.from, v.to));
    }

    byte[] octets() {
        Value v = expect(0x04);
        return Arrays.copyOfRange(data, v.from, v.to);
    }

    byte[] bits() {
        Value v = expect(0x03);
        return Arrays.copyOfRange(data, v.from + 1, v.to);
    }

    boolean isObjectId() {
        return position < end && data[position] == 0x06;
    }

    boolean isContext(int number) {
        return position < end && (data[position] & 0xFF) == 0xA0 + number;
    }

    Der context() {
        Value v = next();
        return new Der(data, v.from, v.to);
    }

    String objectId() {
        Value v = expect(0x06);
        StringBuilder id = new StringBuilder();
        long part = 0;
        boolean first = true;
        for (int i = v.from; i < v.to; i++) {
            part = part << 7 | data[i] & 0x7F;
            if ((data[i] & 0x80) == 0) {
                if (first) {
                    long top = Math.min(part / 40, 2);
                    id.append(top).append('.').append(part - 40 * top);
                    first = false;
                } else {
                    id.append('.').append(part);
                }
                part = 0;
            }
        }
        return id.toString();
    }
}
