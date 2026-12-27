package com.example.universal_memory_application

import kotlin.test.Test
import kotlin.test.assertEquals

class SharedLogicAndroidHostTest {
    @Test
    fun applicationGreetingReturnsWelcomeMessage() {
        assertEquals("Welcome to UniversalMemory", applicationGreeting())
    }
}
