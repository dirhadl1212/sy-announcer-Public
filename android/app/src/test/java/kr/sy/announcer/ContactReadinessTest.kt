package kr.sy.announcer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContactReadinessTest {
    @Test fun localIntakeDoesNotWaitWithoutWorkingHelperAndPermission() {
        assertFalse(ContactReadiness.available(true, false, false, false, false))
        assertFalse(ContactReadiness.available(true, true, false, true, true))
        assertFalse(ContactReadiness.available(true, false, true, true, true))
        assertTrue(ContactReadiness.available(true, true, true, false, false))
    }

    @Test fun remoteLookupDoesNotRequireLocalContacts() {
        assertFalse(ContactReadiness.available(false, true, true, false, false))
        assertTrue(ContactReadiness.available(false, false, false, true, false))
        assertTrue(ContactReadiness.available(false, false, false, false, true))
    }

    @Test fun onlyFreshStrongCacheCanBeUsedForIntake() {
        val result = Contact.Found("01000000000", true, "테스트 차량")
        assertTrue(ContactReadiness.reusable(result, true))
        assertFalse(ContactReadiness.reusable(result.copy(at = 0L), true))
        assertFalse(ContactReadiness.reusable(result.copy(phone = ""), true))
        assertFalse(ContactReadiness.reusable(result.copy(name = ""), true))
        assertFalse(ContactReadiness.reusable(result.copy(strong = false), true))
        assertTrue(ContactReadiness.reusable(result.copy(strong = false), false))
        assertFalse(ContactReadiness.reusable(null, true))
    }
}
