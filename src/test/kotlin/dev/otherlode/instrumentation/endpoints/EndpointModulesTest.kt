package dev.otherlode.instrumentation.endpoints

import dev.otherlode.instrumentation.endpoints.api.AdviceBinder
import dev.otherlode.instrumentation.endpoints.api.EndpointModule
import net.bytebuddy.description.type.TypeDescription
import net.bytebuddy.dynamic.DynamicType
import net.bytebuddy.matcher.ElementMatcher
import net.bytebuddy.matcher.ElementMatchers.none
import java.io.File
import java.net.URLClassLoader
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ThrowingModule : EndpointModule {
    init {
        throw IllegalStateException("cannot construct")
    }

    override val name: String = "throwing"

    override fun typeMatcher(): ElementMatcher<in TypeDescription> = none()

    override fun transform(
        builder: DynamicType.Builder<*>,
        typeDescription: TypeDescription,
        advice: AdviceBinder,
        classLoader: ClassLoader?,
    ): DynamicType.Builder<*> = builder
}

class EndpointModulesTest {
    @Test
    fun `a provider that cannot be constructed or found does not hide the modules listed beside it`() {
        val root = Files.createTempDirectory("otherlode-modules")
        val services = root.resolve("META-INF/services/${EndpointModule::class.java.name}")
        Files.createDirectories(services.parent)
        Files.writeString(services, "${ThrowingModule::class.java.name}\n${FakeRouterModule::class.java.name}\ncom.example.Missing\n")
        val loader = URLClassLoader(arrayOf(root.toUri().toURL()), EndpointModulesTest::class.java.classLoader)

        val names = EndpointModules.discover(loader).map { it.name }

        assertTrue("fake-router" in names, "the module after the unconstructible one is still found: $names")
        assertFalse("throwing" in names)
    }

    private fun loaderListing(vararg providers: String): ClassLoader {
        val root = Files.createTempDirectory("otherlode-modules")
        val services = root.resolve("META-INF/services/${EndpointModule::class.java.name}")
        Files.createDirectories(services.parent)
        Files.writeString(services, providers.joinToString("\n", postfix = "\n"))
        return URLClassLoader(arrayOf(root.toUri().toURL()), EndpointModulesTest::class.java.classLoader)
    }

    @Test
    fun `a search that skipped a provider or stopped early says so, and a clean one does not`() {
        assertNotNull(EndpointModules.search(loaderListing(ThrowingModule::class.java.name)).failure)
        assertNotNull(EndpointModules.search(loaderListing("com.example.Missing")).failure)
        assertNotNull(EndpointModules.search(loaderListing("not a class name")).failure)
        assertNull(EndpointModules.search(loaderListing(FakeRouterModule::class.java.name)).failure)
    }

    @Test
    fun `the shipped names are the modules in the agent jar`() {
        val jar = File(checkNotNull(System.getProperty("otherlode.agent.shadedJar")) { "otherlode.agent.shadedJar is not set" })
        val names =
            URLClassLoader(arrayOf(jar.toURI().toURL()), ClassLoader.getPlatformClassLoader()).use { loader ->
                val modules = loader.loadClass(EndpointModules::class.java.name)
                val found = modules.getMethod("discover", ClassLoader::class.java).invoke(modules.getField("INSTANCE").get(null), loader) as List<*>
                val getName = loader.loadClass(EndpointModule::class.java.name).getMethod("getName")
                found.map { getName.invoke(it) as String }
            }

        assertEquals(names, EndpointModules.SHIPPED)
    }
}
