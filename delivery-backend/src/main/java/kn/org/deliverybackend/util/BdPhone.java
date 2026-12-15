package kn.org.deliverybackend.util;

import kn.org.deliverybackend.exception.InvalidRequestException;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Bangladeshi mobile numbers, the only kind the shop delivers to: 11 digits starting 013–019 (Grameenphone, Robi,
 * Airtel, Banglalink, Teletalk). Typed any common way ("01712-345678", "+880 1712 345678", "8801712345678") and kept
 * one way: "01712345678".
 */
public final class BdPhone {

    public static final String MESSAGE = "Enter a Bangladeshi mobile number, like 01712-345678.";

    /** After spaces, dashes, dots and brackets are taken out: an optional 88 / +88, then 01[3-9] and 8 more digits. */
    private static final Pattern MOBILE = Pattern.compile("^(?:\\+?88)?(01[3-9]\\d{8})$");

    private BdPhone() {
    }

    /** The number as the shop keeps it ("01712345678"), or null when it isn't a Bangladeshi mobile number. */
    public static String normalize(String raw) {
        if (raw == null) return null;
        String compact = raw.replaceAll("[\\s\\-().]", "");
        Matcher m = MOBILE.matcher(compact);
        return m.matches() ? m.group(1) : null;
    }

    public static boolean isValid(String raw) {
        return normalize(raw) != null;
    }

    /** The number as the shop keeps it; refused, with a message for the customer, when it isn't a BD mobile number. */
    public static String require(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new InvalidRequestException("Add your mobile number: the courier calls it to deliver.");
        }
        String phone = normalize(raw);
        if (phone == null) throw new InvalidRequestException(MESSAGE);
        return phone;
    }
}
