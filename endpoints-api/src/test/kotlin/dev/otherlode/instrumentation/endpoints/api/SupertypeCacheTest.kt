package dev.otherlode.instrumentation.endpoints.api

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

private const val INITIALISED = "otherlode.test.supertype.initialised"

class SupertypeWithInitialiser {
    companion object {
        init {
            System.setProperty(INITIALISED, "true")
        }
    }
}

class SupertypeCacheTest {
    @Test
    fun `loading a supertype runs none of its static initialiser`() {
        val name = "${SupertypeCacheTest::class.java.packageName}.SupertypeWithInitialiser"
        val loader = SupertypeCacheTest::class.java.classLoader

        assertNotNull(SupertypeCache().loadedClass(name, loader))
        assertNull(System.getProperty(INITIALISED))

        try {
            Class.forName(name, true, loader)
            assertEquals("true", System.getProperty(INITIALISED), "the fixture's initialiser does set the flag")
        } finally {
            System.clearProperty(INITIALISED)
        }
    }
}
