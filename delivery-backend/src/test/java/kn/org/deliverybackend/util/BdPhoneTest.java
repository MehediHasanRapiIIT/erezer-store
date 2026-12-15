package kn.org.deliverybackend.util;

import kn.org.deliverybackend.exception.InvalidRequestException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Only Bangladeshi mobile numbers, typed any common way, kept as 01XXXXXXXXX. */
class BdPhoneTest {

    @Test
    void theCommonWaysOfTypingOneNumberAreTheSame() {
        for (String typed : new String[] {"01712345678", "01712-345678", "017 1234 5678", "+8801712345678", "8801712345678",
                "+880 1712-345678", "(+88) 01712345678", "+88 017.1234.5678"}) {
            assertEquals("01712345678", BdPhone.normalize(typed), typed);
        }
    }

    @Test
    void everyOperatorPrefixIsAccepted() {
        for (String prefix : new String[] {"013", "014", "015", "016", "017", "018", "019"}) {
            assertEquals(prefix + "12345678", BdPhone.normalize(prefix + "12345678"));
        }
    }

    @Test
    void numbersThatCantBeABangladeshiMobileAreRefused() {
        for (String typed : new String[] {"0123456789", "01112345678", "01212345678", "0171234567", "017123456789",
                "02-9876543", "+447911123456", "1712345678", "abc", ""}) {
            assertNull(BdPhone.normalize(typed), typed);
        }
        assertNull(BdPhone.normalize(null));
    }

    @Test
    void requireExplainsWhatToType() {
        assertEquals("01812345678", BdPhone.require(" 01812-345678 "));
        assertEquals(BdPhone.MESSAGE, assertThrows(InvalidRequestException.class, () -> BdPhone.require("12345")).getMessage());
        assertEquals("Add your mobile number: the courier calls it to deliver.",
                assertThrows(InvalidRequestException.class, () -> BdPhone.require("  ")).getMessage());
    }
}
