package com.gravo.Meher.utils;

import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import com.gravo.Meher.models.Order;

/**
 * Formatting and validation for Gravo Base-32 order IDs.
 *
 * <p>Sequence allocation must happen in the trusted Cloud Function transaction.
 * This class deliberately does not read or write the counter from Android.</p>
 */
public final class OrderId {

    /** Crockford Base-32 alphabet: excludes I, L, O, and U. */
    public static final String ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";
    private static final ZoneId ORDER_ZONE = ZoneId.of("Asia/Kolkata");
    private static final BigInteger BASE = BigInteger.valueOf(ALPHABET.length());

    private OrderId() {
        // Utility class.
    }

    /**
     * Formats an ID for a timestamp using the IST date and a backend-assigned sequence.
     *
     * @param issuedAt order creation instant
     * @param orderType 1 for normal delivery, 2 for instant delivery
     * @param sequence positive, atomically allocated sequence
     */
    public static String format(Instant issuedAt, int orderType, BigInteger sequence) {
        if (issuedAt == null) {
            throw new IllegalArgumentException("issuedAt is required.");
        }
        LocalDateTime istDate = LocalDateTime.ofInstant(issuedAt, ORDER_ZONE);
        return format(istDate.getYear(), istDate.getMonthValue(), istDate.getDayOfMonth(),
                orderType, sequence);
    }

    /**
     * Formats the date/type prefix and variable-length Base-32 sequence.
     */
    public static String format(int year, int month, int day, int orderType,
                                BigInteger sequence) {
        if (year < 0 || month < 1 || month > 12 || day < 1 || day > 31) {
            throw new IllegalArgumentException("Invalid order date.");
        }
        int maxDay = month == 2 ? 29
                : (month == 4 || month == 6 || month == 9 || month == 11 ? 30 : 31);
        if (day > maxDay) {
            throw new IllegalArgumentException("Invalid day for order month.");
        }
        if (orderType != 1 && orderType != 2) {
            throw new IllegalArgumentException("Order type must be 1 (normal) or 2 (instant).");
        }
        if (sequence == null || sequence.signum() <= 0) {
            throw new IllegalArgumentException("Sequence must be positive.");
        }

        char yearCode = (char) ('0' + (year % 10));
        char monthCode = ALPHABET.charAt(month);
        char dayCode = ALPHABET.charAt(day);
        char typeCode = ALPHABET.charAt(orderType);
        return new StringBuilder(5)
                .append(yearCode)
                .append(monthCode)
                .append(dayCode)
                .append(typeCode)
                .append(encodeSequence(sequence))
                .toString();
    }

    /**
     * Encodes a positive sequence without padding: 1..31 use one digit, 32 begins
     * a two-digit value, 1024 begins a three-digit value, and so on.
     */
    public static String encodeSequence(BigInteger sequence) {
        if (sequence == null || sequence.signum() <= 0) {
            throw new IllegalArgumentException("Sequence must be positive.");
        }
        StringBuilder encoded = new StringBuilder();
        BigInteger value = sequence;
        while (value.signum() > 0) {
            BigInteger[] part = value.divideAndRemainder(BASE);
            encoded.append(ALPHABET.charAt(part[1].intValue()));
            value = part[0];
        }
        return encoded.reverse().toString();
    }

    /**
     * Accepts new variable-length IDs and existing legacy 10-digit IDs.
     */
    public static boolean isSupported(String value) {
        if (value == null || !value.equals(value.trim())) {
            return false;
        }
        if (value.matches("[0-9]{10}")) {
            return true;
        }
        if (value.length() < 5 || value.charAt(0) < '0' || value.charAt(0) > '9') {
            return false;
        }

        int month = ALPHABET.indexOf(value.charAt(1));
        int day = ALPHABET.indexOf(value.charAt(2));
        int orderType = ALPHABET.indexOf(value.charAt(3));
        if (month < 1 || month > 12 || day < 1 || day > 31 ||
                (orderType != 1 && orderType != 2)) {
            return false;
        }
        int maxDay = month == 2 ? 29
                : (month == 4 || month == 6 || month == 9 || month == 11 ? 30 : 31);
        if (day > maxDay) {
            return false;
        }

        // A canonical base-32 integer has no leading zero and must be positive.
        if (ALPHABET.indexOf(value.charAt(4)) <= 0) {
            return false;
        }
        for (int i = 4; i < value.length(); i++) {
            if (ALPHABET.indexOf(value.charAt(i)) < 0) {
                return false;
            }
        }
        return true;
    }
}
