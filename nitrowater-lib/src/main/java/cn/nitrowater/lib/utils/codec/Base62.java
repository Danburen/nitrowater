package cn.nitrowater.lib.utils.codec;

import java.math.BigInteger;

/**
 * Minimal Base62 codec used to shorten numeric identifiers.
 *
 * <p>Digits follow {@code 0-9A-Za-z}; the encoding is not reversible with this class.</p>
 */
public final class Base62 {
    private static final char[] DIGITS =
            "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz".toCharArray();
    private static final BigInteger BASE = BigInteger.valueOf(62);

    private Base62() {
    }

    /**
     * Encodes a non-negative number as Base62.
     *
     * <p>Zero and negative values are treated as zero and encode to {@code "0"}.</p>
     *
     * @param num number to encode
     * @return Base62 representation, never empty
     */
    public static String encode(long num) {
        BigInteger val = BigInteger.valueOf(num);
        StringBuilder sb = new StringBuilder();
        while (val.compareTo(BigInteger.ZERO) > 0) {
            sb.insert(0, DIGITS[val.mod(BASE).intValue()]);
            val = val.divide(BASE);
        }
        return sb.isEmpty() ? "0" : sb.toString();
    }
}
