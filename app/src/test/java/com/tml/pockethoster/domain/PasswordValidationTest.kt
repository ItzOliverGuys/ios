package com.tml.pockethoster.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PasswordValidationTest {
    @Test
    fun emptyAndNormalPasswordsAreValid() {
        assertNull(ServerConfigValidator.validatePassword(""))
        assertNull(ServerConfigValidator.validatePassword("hunter 2!"))
        assertNull(ServerConfigValidator.validatePassword("x".repeat(ServerConfigValidator.MAX_PASSWORD_LENGTH)))
    }

    @Test
    fun tooLongOrBrokenPasswordsAreRefused() {
        assertEquals(
            ValidationIssue.PASSWORD_TOO_LONG,
            ServerConfigValidator.validatePassword("x".repeat(ServerConfigValidator.MAX_PASSWORD_LENGTH + 1)),
        )
        assertEquals(ValidationIssue.PASSWORD_INVALID, ServerConfigValidator.validatePassword("a\nb"))
        assertEquals(ValidationIssue.PASSWORD_INVALID, ServerConfigValidator.validatePassword(" padded"))
        assertEquals(ValidationIssue.PASSWORD_INVALID, ServerConfigValidator.validatePassword("padded "))
    }
}
