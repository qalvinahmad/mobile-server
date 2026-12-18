package com.qalvinahmad.mobileserver.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class JevManagerTest {

    private val template = "TYPESAFE_API_KEY=\nTYPESAFE_MODEL=jev-latest\n# Required\nTEXT_MODEL_API_KEY=\n"

    @Test
    fun `keys replace the empty template lines and the rest stays`() {
        val env = JevManager.mergeEnv(template, mapOf(JevManager.TYPESAFE to "a=1", JevManager.TEXT to "b"))
        assertEquals("TYPESAFE_MODEL=jev-latest\n# Required\nTYPESAFE_API_KEY=a=1\nTEXT_MODEL_API_KEY=b\n", env)
        assertEquals("a=1", JevManager.envValue(env, JevManager.TYPESAFE))
    }

    @Test
    fun `saving one key keeps the other`() {
        val first = JevManager.mergeEnv(template, mapOf(JevManager.TEXT to "keep"))
        val second = JevManager.mergeEnv(first, mapOf(JevManager.TYPESAFE to "new"))
        assertEquals("keep", JevManager.envValue(second, JevManager.TEXT))
        assertEquals("new", JevManager.envValue(second, JevManager.TYPESAFE))
    }

    @Test
    fun `a key cannot add another line`() {
        assertThrows(IllegalArgumentException::class.java) {
            JevManager.mergeEnv(template, mapOf(JevManager.TEXT to "x\nTEXT_MODEL_BASE_URL=http://evil"))
        }
        assertEquals("", JevManager.envValue(template, JevManager.TEXT))
    }
}
