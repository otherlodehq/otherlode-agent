package dev.otherlode.config

import java.time.Duration
import java.util.UUID
import java.util.logging.Handler
import java.util.logging.LogRecord
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import java.util.logging.Level as JulLevel
import java.util.logging.Logger as JulLogger

class AgentConfigTest {
    @Test
    fun `null args fall back to defaults`() {
        val config = AgentConfig.parse(null, env = { null }, systemProperties = { null }, detectServiceName = { null })

        assertEquals("unknown_service:java", config.serviceName)
        assertEquals(null, config.serviceNamespace)
        assertEquals(null, config.environment)
        assertEquals(null, config.serviceVersion)
        assertNotNull(config.serviceInstanceId)
        assertEquals(Duration.ofSeconds(60), config.flushInterval)
        assertEquals("http://localhost:4319", config.exportUrl)
        assertEquals(emptyList(), config.includePackages)
        assertEquals(emptyList(), config.excludePackages)
        assertEquals(false, config.staticBaselineEnabled)
        assertEquals(true, config.classListingEnabled)
        assertEquals(true, config.enabled)
        assertEquals(true, config.endpointsEnabled)
        assertEquals(false, config.otelBridgeEnabled)
        assertEquals(false, config.testRun)
        assertEquals(null, config.authToken)
    }

    @Test
    fun `staticBaselineEnabled defaults to false and can be opted into`() {
        assertEquals(false, AgentConfig.parse("serviceName=checkout").staticBaselineEnabled)
        assertEquals(true, AgentConfig.parse("staticBaselineEnabled=true").staticBaselineEnabled)
    }

    @Test
    fun `staticBaselineEnabled is case-insensitive, and an unparseable value warns and falls back to the default of false`() {
        assertEquals(true, AgentConfig.parse("staticBaselineEnabled=TRUE").staticBaselineEnabled)
        assertEquals(false, AgentConfig.parse("staticBaselineEnabled=yes").staticBaselineEnabled)
    }

    @Test
    fun `classListingEnabled defaults to true and each source can turn it off`() {
        assertEquals(true, parseQuietly("serviceName=checkout").classListingEnabled)
        assertEquals(false, parseQuietly("classListingEnabled=false").classListingEnabled)

        val fromProperty =
            AgentConfig.parse(null, env = { null }, systemProperties = mapOf("otherlode.class.listing.enabled" to "false")::get)
        assertEquals(false, fromProperty.classListingEnabled)

        val fromEnv =
            AgentConfig.parse(null, env = mapOf("OTHERLODE_CLASS_LISTING_ENABLED" to "false")::get, systemProperties = { null })
        assertEquals(false, fromEnv.classListingEnabled)
    }

    @Test
    fun `classListingEnabled is case-insensitive, and an unparseable value warns and falls back to the default of true`() {
        assertEquals(false, parseQuietly("classListingEnabled=FALSE").classListingEnabled)

        var config: AgentConfig? = null
        val warnings = warningsFrom { config = parseQuietly("classListingEnabled=yes") }

        assertEquals(true, config!!.classListingEnabled)
        assertEquals(
            listOf("otherlode: classListingEnabled must be 'true' or 'false', ignoring 'yes' and using the default of true"),
            warnings,
        )
    }

    @Test
    fun `enabled defaults to true and can be turned off`() {
        assertEquals(true, AgentConfig.parse(null).enabled)
        assertEquals(true, AgentConfig.parse("enabled=true").enabled)
        assertEquals(false, AgentConfig.parse("enabled=false").enabled)
    }

    @Test
    fun `enabled is case-insensitive, and an unparseable value warns and falls back to the default of true`() {
        assertEquals(false, AgentConfig.parse("enabled=FALSE").enabled)
        assertEquals(true, AgentConfig.parse("enabled=maybe").enabled)
    }

    @Test
    fun `endpointsEnabled defaults to true and can be turned off`() {
        assertEquals(true, AgentConfig.parse(null).endpointsEnabled)
        assertEquals(true, AgentConfig.parse("endpointsEnabled=true").endpointsEnabled)
        assertEquals(false, AgentConfig.parse("endpointsEnabled=false").endpointsEnabled)
    }

    @Test
    fun `endpointsEnabled is case-insensitive, and an unparseable value warns and falls back to the default of true`() {
        assertEquals(false, AgentConfig.parse("endpointsEnabled=FALSE").endpointsEnabled)
        assertEquals(true, AgentConfig.parse("endpointsEnabled=maybe").endpointsEnabled)
    }

    @Test
    fun `endpointsEnabled resolves from a system property and an environment variable`() {
        val fromProperty = AgentConfig.parse(null, systemProperties = mapOf("otherlode.endpoints.enabled" to "false")::get)
        assertEquals(false, fromProperty.endpointsEnabled)

        val fromEnv = AgentConfig.parse(null, env = mapOf("OTHERLODE_ENDPOINTS_ENABLED" to "false")::get)
        assertEquals(false, fromEnv.endpointsEnabled)
    }

    @Test
    fun `otelBridgeEnabled defaults to false and can be opted into`() {
        assertEquals(false, AgentConfig.parse(null).otelBridgeEnabled)
        assertEquals(false, AgentConfig.parse("otelBridgeEnabled=false").otelBridgeEnabled)
        assertEquals(true, AgentConfig.parse("otelBridgeEnabled=true").otelBridgeEnabled)
    }

    @Test
    fun `otelBridgeEnabled is case-insensitive, and an unparseable value warns and falls back to the default of false`() {
        assertEquals(true, AgentConfig.parse("otelBridgeEnabled=TRUE").otelBridgeEnabled)
        assertEquals(false, AgentConfig.parse("otelBridgeEnabled=maybe").otelBridgeEnabled)
    }

    @Test
    fun `otelBridgeEnabled resolves from a system property and an environment variable`() {
        val fromProperty = AgentConfig.parse(null, systemProperties = mapOf("otherlode.otel.bridge.enabled" to "true")::get)
        assertEquals(true, fromProperty.otelBridgeEnabled)

        val fromEnv = AgentConfig.parse(null, env = mapOf("OTHERLODE_OTEL_BRIDGE_ENABLED" to "true")::get)
        assertEquals(true, fromEnv.otelBridgeEnabled)
    }

    @Test
    fun `testRun defaults to false and can be opted into`() {
        assertEquals(false, parseQuietly("serviceName=checkout").testRun)
        assertEquals(true, parseQuietly("testRun=true").testRun)
        assertEquals(true, parseQuietly("testRun=TRUE").testRun)
        assertEquals(false, parseQuietly("testRun=maybe").testRun)
    }

    @Test
    fun `testRun resolves from a system property and an environment variable`() {
        val fromProperty = AgentConfig.parse(null, env = { null }, systemProperties = mapOf("otherlode.test.run" to "true")::get)
        assertEquals(true, fromProperty.testRun)

        val fromEnv = AgentConfig.parse(null, env = mapOf("OTHERLODE_TEST_RUN" to "true")::get, systemProperties = { null })
        assertEquals(true, fromEnv.testRun)
    }

    @Test
    fun `a test run that no source names an environment for reports to test`() {
        assertEquals("test", parseQuietly("testRun=true").environment)
        assertEquals(null, parseQuietly("testRun=false").environment)
    }

    @Test
    fun `a test run keeps an environment that any source names`() {
        assertEquals("ci", parseQuietly("testRun=true,environment=ci").environment)

        val fromOtel = parseQuietly("testRun=true", env = mapOf("OTEL_RESOURCE_ATTRIBUTES" to "deployment.environment.name=ci")::get)
        assertEquals("ci", fromOtel.environment)
    }

    @Test
    fun `excludePackages splits on semicolons, trims whitespace, and drops a trailing dot`() {
        val config = AgentConfig.parse("excludePackages=com.acme.internal ; com.acme.legacy.;com.other")

        assertEquals(listOf("com.acme.internal", "com.acme.legacy", "com.other"), config.excludePackages)
    }

    @Test
    fun `excludePackages defaults to empty`() {
        assertEquals(emptyList(), AgentConfig.parse("serviceName=checkout").excludePackages)
    }

    @Test
    fun `parses comma-separated key=value pairs`() {
        val config =
            AgentConfig.parse(
                "serviceName=checkout,serviceVersion=1.2.3,environment=prod," +
                    "exportUrl=https://collector.example.com,flushIntervalSeconds=30",
            )

        assertEquals("checkout", config.serviceName)
        assertEquals("1.2.3", config.serviceVersion)
        assertEquals("prod", config.environment)
        assertEquals("https://collector.example.com", config.exportUrl)
        assertEquals(Duration.ofSeconds(30), config.flushInterval)
    }

    @Test
    fun `blank args string behaves like null`() {
        val config = AgentConfig.parse("   ", env = { null }, systemProperties = { null }, detectServiceName = { null })

        assertEquals("unknown_service:java", config.serviceName)
    }

    @Test
    fun `malformed pairs without an equals sign are ignored`() {
        val config = AgentConfig.parse("serviceName=checkout,garbage,environment=prod")

        assertEquals("checkout", config.serviceName)
        assertEquals("prod", config.environment)
    }

    @Test
    fun `explicit serviceInstanceId is honored`() {
        val config = AgentConfig.parse("serviceInstanceId=instance-42")

        assertEquals("instance-42", config.serviceInstanceId)
    }

    @Test
    fun `includePackages splits on semicolons and trims whitespace`() {
        val config = AgentConfig.parse("includePackages=com.acme ; com.acme.internal;com.other")

        assertEquals(listOf("com.acme", "com.acme.internal", "com.other"), config.includePackages)
    }

    @Test
    fun `a zero flushIntervalSeconds falls back to the default instead of producing an invalid schedule`() {
        val config = AgentConfig.parse("flushIntervalSeconds=0")

        assertEquals(Duration.ofSeconds(60), config.flushInterval)
    }

    @Test
    fun `a flushIntervalSeconds longer than a day falls back to the default, so the schedule can be built`() {
        val config = AgentConfig.parse("flushIntervalSeconds=9223372036854775807")

        assertEquals(Duration.ofSeconds(60), config.flushInterval)
        assertEquals(Duration.ofDays(1), AgentConfig.parse("flushIntervalSeconds=86400").flushInterval)
    }

    @Test
    fun `a negative flushIntervalSeconds falls back to the default`() {
        val config = AgentConfig.parse("flushIntervalSeconds=-5")

        assertEquals(Duration.ofSeconds(60), config.flushInterval)
    }

    @Test
    fun `trimNativeHeapIntervalMinutes defaults to sixty minutes`() {
        assertEquals(Duration.ofMinutes(60), AgentConfig.parse(null).trimNativeHeapInterval)
    }

    @Test
    fun `trimNativeHeapIntervalMinutes takes a whole number from zero to a day, and zero turns the trim off`() {
        assertEquals(Duration.ofMinutes(15), AgentConfig.parse("trimNativeHeapIntervalMinutes=15").trimNativeHeapInterval)
        assertEquals(Duration.ZERO, AgentConfig.parse("trimNativeHeapIntervalMinutes=0").trimNativeHeapInterval)
        assertEquals(Duration.ofDays(1), AgentConfig.parse("trimNativeHeapIntervalMinutes=1440").trimNativeHeapInterval)
    }

    @Test
    fun `an invalid trimNativeHeapIntervalMinutes falls back to the default with one warning`() {
        for (raw in listOf("1441", "-1", "soon", "1.5", "9223372036854775807")) {
            lateinit var config: AgentConfig
            val warnings = warningsFrom { config = AgentConfig.parse("trimNativeHeapIntervalMinutes=$raw") }

            assertEquals(Duration.ofMinutes(60), config.trimNativeHeapInterval, raw)
            assertEquals(1, warnings.count { "trimNativeHeapIntervalMinutes" in it && "'$raw'" in it }, "$raw: $warnings")
        }
    }

    @Test
    fun `trimNativeHeapIntervalMinutes resolves from the system property and the environment variable`() {
        val property = "otherlode.trim.native.heap.interval.minutes"
        val variable = "OTHERLODE_TRIM_NATIVE_HEAP_INTERVAL_MINUTES"
        val fromProperty = AgentConfig.parse(null, env = { null }, systemProperties = { "5".takeIf { _ -> it == property } })
        val fromEnv = AgentConfig.parse(null, env = { "7".takeIf { _ -> it == variable } }, systemProperties = { null })

        assertEquals(Duration.ofMinutes(5), fromProperty.trimNativeHeapInterval)
        assertEquals(Duration.ofMinutes(7), fromEnv.trimNativeHeapInterval)
    }

    @Test
    fun `a non-numeric flushIntervalSeconds falls back to the default`() {
        val config = AgentConfig.parse("flushIntervalSeconds=soon")

        assertEquals(Duration.ofSeconds(60), config.flushInterval)
    }

    @Test
    fun `a trailing slash on the endpoint is dropped so request paths do not get a double slash`() {
        assertEquals("https://collector.example.com", AgentConfig.parse("exportUrl=https://collector.example.com/").exportUrl)
        assertEquals("http://host:4319/base", AgentConfig.parse("exportUrl=http://host:4319/base//").exportUrl)
    }

    @Test
    fun `an unknown option key is ignored without disturbing the known ones`() {
        val config = AgentConfig.parse("serviceName=checkout,includePackage=com.acme")

        assertEquals("checkout", config.serviceName)
        assertEquals(emptyList(), config.includePackages, "the typo'd key must not silently act as includePackages")
    }

    @Test
    fun `a trailing dot on an includePackages prefix is dropped`() {
        val config = AgentConfig.parse("includePackages=com.acme.;com.other")

        assertEquals(listOf("com.acme", "com.other"), config.includePackages)
    }

    @Test
    fun `authToken is null when neither the option nor the env var is set`() {
        val config = AgentConfig.parse("serviceName=checkout", env = { null })

        assertEquals(null, config.authToken)
    }

    @Test
    fun `authToken option is used when set`() {
        val config = AgentConfig.parse("authToken=abc", env = { null })

        assertEquals("abc", config.authToken)
    }

    @Test
    fun `authToken falls back to OTHERLODE_AUTH_TOKEN when the option is not set`() {
        val env = mapOf("OTHERLODE_AUTH_TOKEN" to "xyz")
        val config = AgentConfig.parse("serviceName=checkout", env = env::get)

        assertEquals("xyz", config.authToken)
    }

    @Test
    fun `authToken option wins when both the option and the env var are set`() {
        val env = mapOf("OTHERLODE_AUTH_TOKEN" to "xyz")
        val config = AgentConfig.parse("authToken=abc", env = env::get)

        assertEquals("abc", config.authToken)
    }

    @Test
    fun `a blank authToken option falls through to the env var`() {
        val env = mapOf("OTHERLODE_AUTH_TOKEN" to "xyz")
        val config = AgentConfig.parse("authToken=  ", env = env::get)

        assertEquals("xyz", config.authToken)
    }

    @Test
    fun `a blank OTHERLODE_AUTH_TOKEN with no option gives null`() {
        val env = mapOf("OTHERLODE_AUTH_TOKEN" to "   ")
        val config = AgentConfig.parse("serviceName=checkout", env = env::get)

        assertEquals(null, config.authToken)
    }

    @Test
    fun `an option can be set from a system property`() {
        val properties = mapOf("otherlode.service.name" to "from-property")
        val config = AgentConfig.parse(null, systemProperties = properties::get)

        assertEquals("from-property", config.serviceName)
    }

    @Test
    fun `an option can be set from an environment variable`() {
        val env = mapOf("OTHERLODE_SERVICE_NAME" to "from-env")
        val config = AgentConfig.parse(null, env = env::get)

        assertEquals("from-env", config.serviceName)
    }

    @Test
    fun `the agent option wins over a system property, which wins over an environment variable`() {
        val allThree =
            AgentConfig.parse(
                "serviceName=from-option",
                systemProperties = mapOf("otherlode.service.name" to "from-property")::get,
                env = mapOf("OTHERLODE_SERVICE_NAME" to "from-env")::get,
            )
        assertEquals("from-option", allThree.serviceName)

        val propertyAndEnv =
            AgentConfig.parse(
                null,
                systemProperties = mapOf("otherlode.service.name" to "from-property")::get,
                env = mapOf("OTHERLODE_SERVICE_NAME" to "from-env")::get,
            )
        assertEquals("from-property", propertyAndEnv.serviceName)
    }

    @Test
    fun `a blank value at any source falls through to the next source instead of masking it`() {
        val config =
            AgentConfig.parse(
                "serviceName=  ",
                systemProperties = mapOf("otherlode.service.name" to "  ")::get,
                env = mapOf("OTHERLODE_SERVICE_NAME" to "from-env")::get,
            )

        assertEquals("from-env", config.serviceName)
    }

    @Test
    fun `enabled can be turned off through the environment, for example to disable the agent per deployment`() {
        val env = mapOf("OTHERLODE_ENABLED" to "false")
        val config = AgentConfig.parse(null, env = env::get)

        assertEquals(false, config.enabled)
    }

    @Test
    fun `the endpoint's scheme is lowercased, and its host and path are kept as given`() {
        assertEquals(
            "http://Collector.Example.com:4319/Base",
            parseQuietly("exportUrl=HTTP://Collector.Example.com:4319/Base/").exportUrl,
        )
        assertEquals("https://collector.example.com", parseQuietly("exportUrl=HTTPS://collector.example.com").exportUrl)
    }

    @Test
    fun `a padded endpoint option is trimmed before its scheme is lowercased`() {
        assertEquals("http://collector.example.com", parseQuietly("exportUrl= Http://collector.example.com ").exportUrl)
    }

    @Test
    fun `a token sent to a plain http endpoint is warned about whatever the scheme's case`() {
        for (scheme in listOf("http", "HTTP", "Http")) {
            val warnings = warningsFrom { parseQuietly("exportUrl=$scheme://collector.example.com,authToken=abc") }

            assertEquals(1, warnings.count { it.contains("plain http") }, "scheme $scheme")
        }
    }

    @Test
    fun `a token from OTHERLODE_AUTH_TOKEN sent to a plain http endpoint is warned about`() {
        val env = mapOf("OTHERLODE_AUTH_TOKEN" to "xyz")
        val warnings = warningsFrom { parseQuietly("exportUrl=HTTP://collector.example.com", env = env::get) }

        assertEquals(1, warnings.count { it.contains("plain http") })
    }

    @Test
    fun `a token sent to the default endpoint gets no plain http warning, since it is a loopback address`() {
        val warnings = warningsFrom { parseQuietly("unknownOption=1,authToken=abc") }

        assertEquals(1, warnings.count { it.contains("unknown agent option") }, "log capture saw nothing")
        assertEquals(0, warnings.count { it.contains("plain http") })
    }

    @Test
    fun `a token sent to a loopback host over plain http is not warned about`() {
        val hosts = listOf("localhost", "LOCALHOST", "127.0.0.1", "127.10.0.5", "[::1]")
        for (host in hosts) {
            val warnings = warningsFrom { parseQuietly("exportUrl=http://$host:4319,unknownOption=1,authToken=abc") }

            assertEquals(1, warnings.count { it.contains("unknown agent option") }, "host $host: log capture saw nothing")
            assertEquals(0, warnings.count { it.contains("plain http") }, "host $host")
        }
    }

    @Test
    fun `a token sent to a host that is not loopback over plain http is warned about`() {
        val hosts = listOf("collector", "10.0.0.5", "localhost.example.com", "[::2]", "128.0.0.1", "127.0.0.1.example.com")
        for (host in hosts) {
            val warnings = warningsFrom { parseQuietly("exportUrl=http://$host:4319,authToken=abc") }

            assertEquals(1, warnings.count { it.contains("plain http") }, "host $host")
        }
    }

    @Test
    fun `a token sent to an https endpoint is not warned about whatever the scheme's case`() {
        for (scheme in listOf("https", "HTTPS")) {
            val warnings = warningsFrom { parseQuietly("exportUrl=$scheme://collector.example.com,unknownOption=1,authToken=abc") }

            assertEquals(1, warnings.count { it.contains("unknown agent option") }, "scheme $scheme: log capture saw nothing")
            assertEquals(0, warnings.count { it.contains("plain http") }, "scheme $scheme")
        }
    }

    @Test
    fun `a plain http endpoint without a token is not warned about`() {
        val warnings = warningsFrom { parseQuietly("exportUrl=HTTP://collector.example.com,unknownOption=1") }

        assertEquals(1, warnings.count { it.contains("unknown agent option") }, "log capture saw nothing")
        assertEquals(0, warnings.count { it.contains("plain http") })
    }

    @Test
    fun `a token with a plain http otherlode dev endpoint refuses the configuration from each source without quoting either`() {
        val url = "http://ingest.otherlode.dev"
        val fromOption = parseQuietly("exportUrl=$url,authToken=tokenmarker").refusals
        val props = mapOf("otherlode.export.url" to url, "otherlode.auth.token" to "tokenmarker")
        val fromProperty = AgentConfig.parse(null, env = { null }, systemProperties = props::get).refusals
        val env = mapOf("OTHERLODE_EXPORT_URL" to url, "OTHERLODE_AUTH_TOKEN" to "tokenmarker")
        val fromEnv = AgentConfig.parse(null, env = env::get, systemProperties = { null }).refusals

        val expected =
            listOf(
                "the agent option exportUrl",
                "the system property otherlode.export.url",
                "the environment variable OTHERLODE_EXPORT_URL",
            )
        for ((refusals, source) in listOf(fromOption, fromProperty, fromEnv).zip(expected)) {
            assertEquals(1, refusals.size, "$refusals")
            assertTrue("must use https for an otherlode.dev host" in refusals.single() && source in refusals.single(), "$refusals")
            assertTrue(
                "ingest.otherlode" !in refusals.single() && "http://" !in refusals.single() && "tokenmarker" !in refusals.single(),
                "$refusals",
            )
        }
    }

    @Test
    fun `an upper-case or bare otherlode dev host is refused with a token over plain http`() {
        for (host in listOf("INGEST.OTHERLODE.DEV", "otherlode.dev", "Otherlode.Dev:80", "ingest.otherlode.dev.", "otherlode.dev.")) {
            lateinit var config: AgentConfig
            val warnings = warningsFrom { config = parseQuietly("exportUrl=HTTP://$host,authToken=abc") }

            assertEquals(1, config.refusals.size, "host $host: ${config.refusals}")
            assertTrue(config.refusals.single().contains("must use https for an otherlode.dev host"), "host $host")
            assertEquals(0, warnings.count { it.contains("plain http") }, "host $host")
        }
    }

    @Test
    fun `a host that only resembles otherlode dev keeps the plain http warning and is not refused`() {
        for (host in listOf("ingest.otherlode.dev.evil.example", "nototherlode.dev")) {
            lateinit var config: AgentConfig
            val warnings = warningsFrom { config = parseQuietly("exportUrl=http://$host,authToken=abc") }

            assertEquals(emptyList(), config.refusals, "host $host")
            assertEquals(1, warnings.count { it.contains("plain http") }, "host $host")
        }
    }

    @Test
    fun `a token with an https otherlode dev endpoint is accepted without a warning`() {
        val warnings =
            warningsFrom {
                assertEquals(
                    emptyList(),
                    parseQuietly("exportUrl=https://ingest.otherlode.dev,unknownOption=1,authToken=abc").refusals,
                )
            }

        assertEquals(1, warnings.count { it.contains("unknown agent option") }, "log capture saw nothing")
        assertEquals(0, warnings.count { it.contains("otherlode: exportUrl") || it.contains("authToken is set") })
    }

    @Test
    fun `a plain http otherlode dev endpoint without a token is accepted`() {
        assertEquals(emptyList(), parseQuietly("exportUrl=http://ingest.otherlode.dev").refusals)
    }

    @Test
    fun `a bad token and a plain http otherlode dev endpoint give one refusal each`() {
        val refusals = parseQuietly("exportUrl=http://ingest.otherlode.dev,authToken=bad token").refusals

        assertEquals(2, refusals.size, "$refusals")
        assertTrue(refusals.any { it.contains("must use https for an otherlode.dev host") }, "$refusals")
    }

    @Test
    fun `a token with no exportUrl warns once that the token goes to the default`() {
        val line = "otherlode: authToken is set but exportUrl is not, so the token goes to the default http://localhost:4319"
        val warnings = warningsFrom { parseQuietly("authToken=abc") }

        assertEquals(listOf(line), warnings.filter { it.contains("authToken is set") })
    }

    @Test
    fun `a token with exportUrl set to the default value warns of nothing, and so does no token`() {
        val explicit = warningsFrom { parseQuietly("exportUrl=http://localhost:4319,unknownOption=1,authToken=abc") }
        val noToken = warningsFrom { parseQuietly("unknownOption=1") }

        assertEquals(1, explicit.count { it.contains("unknown agent option") }, "log capture saw nothing")
        assertEquals(0, explicit.count { it.contains("authToken is set") })
        assertEquals(1, noToken.count { it.contains("unknown agent option") }, "log capture saw nothing")
        assertEquals(0, noToken.count { it.contains("authToken is set") })
    }

    @Test
    fun `a package prefix written as a glob or a path is warned about, since it matches nothing`() {
        val warnings = warningsFrom { parseQuietly("includePackages=com.acme.*;com/other,excludePackages=com.acme.gen.**") }

        assertEquals(3, warnings.count { it.contains("dotted package prefix") }, "$warnings")
        assertTrue(warnings.any { it.contains("'com.acme.*'") && it.contains("'com.acme'") }, "$warnings")
        assertTrue(warnings.any { it.contains("'com/other'") && it.contains("'com.other'") }, "$warnings")
    }

    @Test
    fun `a glob or path prefix is dropped, so it can never be the only include rule`() {
        val config = parseQuietly("includePackages=com.acme.*;com.other;org/third,excludePackages=com.other.gen.*;com.other.internal")

        assertEquals(listOf("com.other"), config.includePackages)
        assertEquals(listOf("com.other.internal"), config.excludePackages)
    }

    @Test
    fun `exportUrl is read from the args, then the system property, then the environment variable`() {
        val properties = mapOf("otherlode.export.url" to "http://from-property:1")
        val env = mapOf("OTHERLODE_EXPORT_URL" to "http://from-env:2")

        assertEquals(
            "http://from-args:3",
            AgentConfig.parse("exportUrl=http://from-args:3", env = env::get, systemProperties = properties::get).exportUrl,
        )
        assertEquals("http://from-property:1", AgentConfig.parse(null, env = env::get, systemProperties = properties::get).exportUrl)
        assertEquals("http://from-env:2", AgentConfig.parse(null, env = env::get, systemProperties = { null }).exportUrl)
    }

    @Test
    fun `each rejected exportUrl refuses the configuration with one message that names the setting and its source`() {
        val rejected =
            mapOf(
                "a missing scheme" to ("/v1/marker" to "absolute http or https URL"),
                "an ftp scheme" to ("ftp://marker.example.com" to "absolute http or https URL"),
                "a query string" to ("http://host:4319/base?key=marker" to "query string"),
                "a fragment" to ("http://host:4319/base#marker" to "fragment"),
                "an unparsable value" to ("not a marker url" to "absolute http or https URL"),
                "an @ in the path" to ("https://host/marker@team" to "@ after the scheme"),
            )
        for ((name, case) in rejected) {
            val (url, reason) = case
            val errors = parseQuietly("exportUrl=$url").refusals

            assertEquals(1, errors.size, "$name: $errors")
            assertTrue(errors.single().contains("exportUrl") && errors.single().contains("agent option"), "$name: $errors")
            assertTrue(reason in errors.single(), "$name gave another reason: $errors")
            assertTrue("marker" !in errors.single(), "$name quoted the value: $errors")
        }
    }

    @Test
    fun `a rejected exportUrl names the system property or environment variable it came from`() {
        val fromProperty = mapOf("otherlode.export.url" to "ftp://x")
        val propertyErrors = AgentConfig.parse(null, env = { null }, systemProperties = fromProperty::get).refusals
        assertTrue(propertyErrors.single().contains("system property otherlode.export.url"), "$propertyErrors")

        val fromEnv = mapOf("OTHERLODE_EXPORT_URL" to "ftp://x")
        val envErrors = AgentConfig.parse(null, env = fromEnv::get, systemProperties = { null }).refusals
        assertTrue(envErrors.single().contains("environment variable OTHERLODE_EXPORT_URL"), "$envErrors")
    }

    @Test
    fun `an underscore host is named in the refusal`() {
        val errors = parseQuietly("exportUrl=http://otherlode_collector:4319").refusals

        assertTrue(errors.single().contains("'otherlode_collector'") && errors.single().contains("underscore"), "$errors")
    }

    @Test
    fun `an exportUrl with a user name or password is refused without quoting any of it`() {
        for (url in listOf(
            "http://user:marker@host:4319",
            "http://user:marker@otherlode_collector:4319",
            "http://my_user:pa/ss@collector:4319",
            "http://user:marker@host:4319?k=1",
        )) {
            val errors = parseQuietly("exportUrl=$url").refusals

            assertEquals(1, errors.size, "$url: $errors")
            assertTrue(errors.single().contains("user name or password"), "$url: $errors")
            assertTrue(listOf("marker", "user:", "my_user", "pa/ss").none { it in errors.single() }, "$url: $errors")
        }
    }

    @Test
    fun `parse logs no ERROR for a refusal, which the agent logs only when it is enabled`() {
        val errors = errorsFrom { assertTrue(parseQuietly("exportUrl=ftp://x").refusals.isNotEmpty()) }

        assertEquals(emptyList(), errors)
    }

    @Test
    fun `a bad exportUrl and a bad token give one refusal each`() {
        val refusals = parseQuietly("exportUrl=ftp://x,authToken=abc\u200Bdef").refusals

        assertEquals(2, refusals.size, "$refusals")
        assertTrue(refusals[0].contains("exportUrl") && refusals[1].contains("authToken"), "$refusals")
    }

    @Test
    fun `a printed configuration masks the token`() {
        val printed = parseQuietly("authToken=secret-marker").toString()

        assertTrue("secret-marker" !in printed && "****" in printed, printed)
    }

    @Test
    fun `an unset exportUrl gives the default and is not refused`() {
        assertEquals(emptyList(), parseQuietly("serviceName=x").refusals)
        assertEquals("http://localhost:4319", parseQuietly("serviceName=x").exportUrl)
    }

    @Test
    fun `a token with a character outside visible ASCII refuses the configuration without logging the token`() {
        val bad =
            listOf(
                "abc\uFEFFmarker",
                "abc\u200Bmarker",
                "abc\u0001marker",
                "abc marker",
                "abc\tmarker",
                "abc\u00E9marker",
                "\uFEFFmarker",
                "marker\u007F",
            )
        for (token in bad) {
            val env = mapOf("OTHERLODE_AUTH_TOKEN" to token)
            val errors = AgentConfig.parse(null, env = env::get, systemProperties = { null }).refusals

            assertEquals(1, errors.size, "$errors")
            assertTrue(errors.single().contains("environment variable OTHERLODE_AUTH_TOKEN"), "$errors")
            assertTrue(!errors.single().contains("marker") && !errors.single().contains("abc"), "$errors")
            assertTrue(!errors.single().contains(token.length.toString()), "$errors")
        }
        val optionErrors = parseQuietly("authToken=abc\u200Bmarker").refusals
        assertTrue(optionErrors.single().contains("agent option authToken"), "$optionErrors")
    }

    @Test
    fun `a plain ASCII token is accepted, and the surrounding whitespace is trimmed first`() {
        val config = parseQuietly("", env = mapOf("OTHERLODE_AUTH_TOKEN" to " abc.DEF-123_~!=\n")::get)

        assertEquals(emptyList(), config.refusals)
        assertEquals("abc.DEF-123_~!=", config.authToken)
    }

    @Test
    fun `an exportUrl with a path keeps its path`() {
        assertEquals("http://host:4319/ingest/v2", parseQuietly("exportUrl=http://host:4319/ingest/v2").exportUrl)
    }

    @Test
    fun `serviceVersion falls back to service version in OTEL_RESOURCE_ATTRIBUTES`() {
        val env = mapOf("OTEL_RESOURCE_ATTRIBUTES" to "service.name=x,service.version=2.4.1")

        assertEquals("2.4.1", parseQuietly("", env = env::get).serviceVersion)
    }

    @Test
    fun `serviceVersion falls back to service version in the otel resource attributes property`() {
        val config =
            AgentConfig.parse(
                null,
                env = mapOf("OTEL_RESOURCE_ATTRIBUTES" to "service.version=from-env")::get,
                systemProperties = mapOf("otel.resource.attributes" to "service.version=from-property")::get,
                detectServiceName = { null },
            )

        assertEquals("from-property", config.serviceVersion)
    }

    @Test
    fun `each Otherlode source beats service version in the OpenTelemetry attributes`() {
        val otelEnv = "OTEL_RESOURCE_ATTRIBUTES" to "service.version=from-otel"

        assertEquals("from-args", parseQuietly("serviceVersion=from-args", env = mapOf(otelEnv)::get).serviceVersion)
        assertEquals(
            "from-property",
            AgentConfig
                .parse(
                    null,
                    env = mapOf(otelEnv)::get,
                    systemProperties = mapOf("otherlode.service.version" to "from-property")::get,
                    detectServiceName = { null },
                ).serviceVersion,
        )
        assertEquals(
            "from-env",
            parseQuietly("", env = mapOf(otelEnv, "OTHERLODE_SERVICE_VERSION" to "from-env")::get).serviceVersion,
        )
    }

    @Test
    fun `a blank Otherlode serviceVersion or a blank OpenTelemetry one falls through`() {
        val env = mapOf("OTEL_RESOURCE_ATTRIBUTES" to "service.version=from-otel")

        assertEquals("from-otel", parseQuietly("serviceVersion=  ", env = env::get).serviceVersion)
        assertEquals(null, parseQuietly("", env = mapOf("OTEL_RESOURCE_ATTRIBUTES" to "service.version=%20")::get).serviceVersion)
    }

    @Test
    fun `service instance id in the OpenTelemetry attributes is ignored`() {
        val env = mapOf("OTEL_RESOURCE_ATTRIBUTES" to "service.instance.id=pod-7")
        val first = parseQuietly("", env = env::get).serviceInstanceId
        val second = parseQuietly("", env = env::get).serviceInstanceId

        assertTrue(first != "pod-7" && second != "pod-7")
        assertTrue(first != second, "each parse draws a fresh random id")
        UUID.fromString(first)
    }

    @Test
    fun `callbackAnnotations is empty by default`() {
        assertEquals(emptyList(), parseQuietly("serviceName=checkout").callbackAnnotations)
    }

    @Test
    fun `callbackAnnotations resolves from agent args, then the system property, then the environment variable`() {
        val property = mapOf("otherlode.callback.annotations" to "com.acme.FromProperty")
        val env = mapOf("OTHERLODE_CALLBACK_ANNOTATIONS" to "com.acme.FromEnv")

        fun written(config: AgentConfig) = config.callbackAnnotations.map { it.written }

        val all =
            AgentConfig.parse(
                "callbackAnnotations=com.acme.FromArgs",
                env = env::get,
                systemProperties = property::get,
                detectServiceName = { null },
            )
        val propertyAndEnv = AgentConfig.parse(null, env = env::get, systemProperties = property::get, detectServiceName = { null })
        val envOnly = AgentConfig.parse(null, env = env::get, systemProperties = { null }, detectServiceName = { null })

        assertEquals(listOf("com.acme.FromArgs"), written(all))
        assertEquals(listOf("com.acme.FromProperty"), written(propertyAndEnv))
        assertEquals(listOf("com.acme.FromEnv"), written(envOnly))
    }

    @Test
    fun `callbackAnnotations keeps well-formed names, with a dollar sign or a dot for a nested type, and normalises the dollar`() {
        var parsed: AgentConfig? = null
        val warnings =
            warningsFrom { parsed = parseQuietly("callbackAnnotations=com.acme.Handler ; com.acme.Bus\$Handler;com.acme.Bus.Handler;a.b") }
        val config = parsed!!

        assertEquals(emptyList(), warnings)
        assertEquals(
            listOf("com.acme.Handler", "com.acme.Bus\$Handler", "com.acme.Bus.Handler", "a.b"),
            config.callbackAnnotations.map { it.written },
        )
        assertEquals(
            listOf("com.acme.Handler", "com.acme.Bus.Handler", "com.acme.Bus.Handler", "a.b"),
            config.callbackAnnotations.map { it.dotted },
        )
    }

    @Test
    fun `callbackAnnotations drops a malformed name with one WARNING each and suggests a spelling where one is obvious`() {
        var config: AgentConfig? = null
        val warnings =
            warningsFrom {
                config =
                    parseQuietly(
                        "callbackAnnotations=com/acme/X;@com.acme.Y;com.acme.*;Handler;com.acme.1X;com.acme.Z.class;com.acme.Kept;com..W",
                    )
            }

        assertEquals(listOf("com.acme.Kept"), config!!.callbackAnnotations.map { it.written })
        assertEquals(7, warnings.size, warnings.toString())
        assertTrue(warnings.all { it.startsWith("otherlode: callbackAnnotations entry '") }, warnings.toString())

        fun warningFor(entry: String) = warnings.single { it.contains("'$entry'") }
        assertTrue(warningFor("com/acme/X").contains("such as 'com.acme.X'"), warningFor("com/acme/X"))
        assertTrue(warningFor("@com.acme.Y").contains("such as 'com.acme.Y'"), warningFor("@com.acme.Y"))
        assertTrue(warningFor("com.acme.Z.class").contains("such as 'com.acme.Z'"), warningFor("com.acme.Z.class"))
        for (entry in listOf("com.acme.*", "Handler", "com.acme.1X", "com..W")) {
            assertTrue(!warningFor(entry).contains("such as"), warningFor(entry))
        }
    }

    @Test
    fun `a blank callbackAnnotations value means none and logs nothing`() {
        var config: AgentConfig? = null
        val warnings = warningsFrom { config = parseQuietly("callbackAnnotations= ; ;") }

        assertEquals(emptyList(), config!!.callbackAnnotations)
        assertEquals(emptyList(), warnings)
    }

    @Test
    fun `sbomPath is unset by default and when blank`() {
        assertNull(parseQuietly("serviceName=checkout").sbomPath)
        assertNull(parseQuietly("sbomPath=  ").sbomPath)
        val blankProperty = mapOf("otherlode.sbom.path" to " ")
        assertNull(AgentConfig.parse(null, env = { null }, systemProperties = blankProperty::get, detectServiceName = { null }).sbomPath)
    }

    @Test
    fun `sbomPath resolves from agent args, then the system property, then the environment variable`() {
        val property = mapOf("otherlode.sbom.path" to "/from/property.json")
        val env = mapOf("OTHERLODE_SBOM_PATH" to "/from/env.json")

        val all =
            AgentConfig.parse(
                "sbomPath=/from/args.json",
                env = env::get,
                systemProperties = property::get,
                detectServiceName = { null },
            )
        val propertyAndEnv = AgentConfig.parse(null, env = env::get, systemProperties = property::get, detectServiceName = { null })
        val envOnly = AgentConfig.parse(null, env = env::get, systemProperties = { null }, detectServiceName = { null })

        assertEquals("/from/args.json", all.sbomPath)
        assertEquals("/from/property.json", propertyAndEnv.sbomPath)
        assertEquals("/from/env.json", envOnly.sbomPath)
    }

    @Test
    fun `sbomPath is a known option, so naming it warns of nothing`() {
        val warnings = warningsFrom { parseQuietly("sbomPath=/app/bom.json") }

        assertEquals(emptyList(), warnings)
    }

    @Test
    fun `disabledEndpointModules is empty by default`() {
        assertEquals(emptyList(), parseQuietly("serviceName=checkout").disabledEndpointModules)
    }

    @Test
    fun `disabledEndpointModules resolves from agent args, then the system property, then the environment variable`() {
        val property = mapOf("otherlode.disabled.endpoint.modules" to "ktor-2")
        val env = mapOf("OTHERLODE_DISABLED_ENDPOINT_MODULES" to "jaxrs")

        val all =
            AgentConfig.parse(
                "disabledEndpointModules=spring-webmvc",
                env = env::get,
                systemProperties = property::get,
                detectServiceName = { null },
            )
        val propertyAndEnv = AgentConfig.parse(null, env = env::get, systemProperties = property::get, detectServiceName = { null })
        val envOnly = AgentConfig.parse(null, env = env::get, systemProperties = { null }, detectServiceName = { null })

        assertEquals(listOf("spring-webmvc"), all.disabledEndpointModules)
        assertEquals(listOf("ktor-2"), propertyAndEnv.disabledEndpointModules)
        assertEquals(listOf("jaxrs"), envOnly.disabledEndpointModules)
    }

    @Test
    fun `disabledEndpointModules splits on semicolons, trims entries and drops blanks, with no warning`() {
        var config: AgentConfig? = null
        val warnings = warningsFrom { config = parseQuietly("disabledEndpointModules= ktor-2 ;; jaxrs ; ;otel") }

        assertEquals(listOf("ktor-2", "jaxrs", "otel"), config!!.disabledEndpointModules)
        assertEquals(emptyList(), warnings)
    }

    @Test
    fun `a blank disabledEndpointModules value means none`() {
        assertEquals(emptyList(), parseQuietly("disabledEndpointModules= ; ;").disabledEndpointModules)
    }

    private fun messagesFrom(block: () -> Unit): List<String> = recordsFrom(block).mapNotNull { it.message }

    @Test
    fun `a token with a comma logs no text of the fragment after it`() {
        val messages = messagesFrom { parseQuietly("authToken=abc,qux,includePackages=x") }

        assertTrue(messages.any { it.contains("authToken") && it.contains("comma") }, "no warning about the comma: $messages")
        assertTrue(messages.none { it.contains("qux") }, "a fragment was logged: $messages")
    }

    @Test
    fun `a token with a comma and an equals sign logs neither side of the fragment after it`() {
        val config =
            AgentConfig.parse("authToken=abc,qux=ghi,includePackages=x", env = {
                null
            }, systemProperties = { null }, detectServiceName = { null })
        val messages = messagesFrom { parseQuietly("authToken=abc,qux=ghi,includePackages=x") }

        assertTrue(messages.any { it.contains("authToken") && it.contains("comma") }, "no warning about the comma: $messages")
        assertTrue(messages.none { it.contains("qux") || it.contains("ghi") }, "a fragment was logged: $messages")
        assertEquals("abc", config.authToken)
        assertEquals(listOf("x"), config.includePackages)
    }

    @Test
    fun `a token with several commas logs none of the fragments and warns once`() {
        val messages = messagesFrom { parseQuietly("authToken=abc,qux,quux,includePackages=x") }

        assertTrue(messages.none { it.contains("qux") || it.contains("quux") }, "a fragment was logged: $messages")
        assertEquals(1, messages.count { it.contains("comma") }, "expected one warning: $messages")
    }

    @Test
    fun `the warning for a token with a comma names the system property and the environment variable`() {
        val messages = messagesFrom { parseQuietly("authToken=abc,qux,includePackages=x") }

        assertTrue(messages.any { it.contains("otherlode.auth.token") && it.contains("OTHERLODE_AUTH_TOKEN") }, "$messages")
    }

    @Test
    fun `a run of fragments after a token ends at the next known key`() {
        val messages = messagesFrom { parseQuietly("authToken=abc,qux,environment=prod,oops") }

        assertTrue(messages.none { it.contains("qux") || it.contains("oops") }, "a fragment was logged: $messages")
        assertEquals(1, messages.count { it.contains("malformed") }, "the fragment after environment is a malformed option: $messages")
    }

    @Test
    fun `a malformed fragment is logged by its position and not by its text`() {
        val messages = messagesFrom { parseQuietly("includePackages=x,oops") }

        assertTrue(messages.any { it.contains("option 2") && it.contains("no '='") }, "no position in: $messages")
        assertTrue(messages.none { it.contains("oops") }, "the fragment was logged: $messages")
    }

    @Test
    fun `an unknown key is still logged by its name and not by its value`() {
        val messages = messagesFrom { parseQuietly("inclduePackages=secretvalue,includePackages=x") }

        assertTrue(messages.any { it.contains("inclduePackages") }, "no unknown key in: $messages")
        assertTrue(messages.none { it.contains("secretvalue") }, "the value was logged: $messages")
    }

    @Test
    fun `an OTHERLODE_ environment variable that names no option is warned about once, by name and never by value`() {
        val variables = mapOf("OTHERLODE_SBOM_PTH" to "s3cret-value")
        val records = recordsFrom { parseWithNames(variables = variables.keys, env = variables::get) }

        assertEquals(
            listOf("otherlode: ignoring unknown environment variable 'OTHERLODE_SBOM_PTH' (no agent option has that name)"),
            records.filter { it.level == JulLevel.WARNING }.mapNotNull { it.message },
        )
        assertTrue(records.none { it.message.orEmpty().contains("s3cret-value") }, "the value was logged")
    }

    @Test
    fun `an otherlode system property that names no option is warned about once, by name and never by value`() {
        val properties = mapOf("otherlode.typo" to "s3cret-value")
        val records = recordsFrom { parseWithNames(properties = properties.keys, systemProperties = properties::get) }

        assertEquals(
            listOf("otherlode: ignoring unknown system property 'otherlode.typo' (no agent option has that name)"),
            records.filter { it.level == JulLevel.WARNING }.mapNotNull { it.message },
        )
        assertTrue(records.none { it.message.orEmpty().contains("s3cret-value") }, "the value was logged")
    }

    @Test
    fun `an environment variable or system property that names an option is not warned about`() {
        val variables = setOf("OTHERLODE_INCLUDE_PACKAGES", "OTHERLODE_SBOM_PATH", "OTHERLODE_AUTH_TOKEN", "OTHERLODE_OTEL_BRIDGE_ENABLED")
        val properties = setOf("otherlode.include.packages", "otherlode.sbom.path", "otherlode.auth.token", "otherlode.otel.bridge.enabled")

        assertEquals(emptyList(), warningsFrom { parseWithNames(variables = variables, properties = properties) })
    }

    @Test
    fun `settings of other Otherlode components and of the testkit are not warned about`() {
        val variables =
            setOf(
                "OTHERLODE_COLLECTOR_LISTEN",
                "OTHERLODE_SERVER_DATABASE_URL",
                "OTHERLODE_TESTKIT_PORT",
                "OTHERLODE_READ_KEY",
                "OTEL_SERVICE_NAME",
                "OTHERLODEX",
            )
        val properties = setOf("otherlode.testkit.port", "otherlode.testkit.startup.timeout.seconds", "otherlodex", "java.home")

        assertEquals(emptyList(), warningsFrom { parseWithNames(variables = variables, properties = properties) })
    }

    @Test
    fun `an environment variable name matches an option ignoring case only where the platform reads it so`() {
        val variables = setOf("OTHERLODE_sbom_path")

        assertEquals(
            listOf("otherlode: ignoring unknown environment variable 'OTHERLODE_sbom_path' (no agent option has that name)"),
            warningsFrom { parseWithNames(variables = variables, ignoreCase = false) },
        )
        assertEquals(emptyList(), warningsFrom { parseWithNames(variables = variables, ignoreCase = true) })
        assertEquals(emptyList(), warningsFrom { parseWithNames(variables = setOf("Otherlode_Sbom_Path"), ignoreCase = true) })
        assertEquals(emptyList(), warningsFrom { parseWithNames(variables = setOf("otherlode_sbom_path"), ignoreCase = false) })
        assertEquals(emptyList(), warningsFrom { parseWithNames(variables = setOf("otherlode_testkit_port"), ignoreCase = true) })
        assertEquals(emptyList(), warningsFrom { parseWithNames(variables = setOf("otherlode_read_key"), ignoreCase = true) })
        assertEquals(
            listOf("otherlode: ignoring unknown environment variable 'OTHERLODE_READ_KEYS' (no agent option has that name)"),
            warningsFrom { parseWithNames(variables = setOf("OTHERLODE_READ_KEYS")) },
        )
        assertEquals(
            listOf("otherlode: ignoring unknown environment variable 'otherlode_sbom_pth' (no agent option has that name)"),
            warningsFrom { parseWithNames(variables = setOf("otherlode_sbom_pth"), ignoreCase = true) },
        )
    }

    @Test
    fun `a system property name is matched with its case`() {
        assertEquals(
            listOf("otherlode: ignoring unknown system property 'otherlode.Sbom.path' (no agent option has that name)"),
            warningsFrom {
                parseWithNames(
                    properties = setOf("otherlode.Sbom.path"),
                    systemProperties = valued("otherlode.Sbom.path"),
                    ignoreCase = true,
                )
            },
        )
        assertEquals(emptyList(), warningsFrom { parseWithNames(properties = setOf("Otherlode.typo"), ignoreCase = true) })
    }

    @Test
    fun `a bare OTHERLODE_ variable or otherlode property is warned about`() {
        assertEquals(
            listOf(
                "otherlode: ignoring unknown system property 'otherlode.' (no agent option has that name)",
                "otherlode: ignoring unknown environment variable 'OTHERLODE_' (no agent option has that name)",
            ),
            warningsFrom {
                parseWithNames(
                    variables = setOf("OTHERLODE_"),
                    properties = setOf("otherlode."),
                    systemProperties = valued("otherlode."),
                )
            },
        )
    }

    @Test
    fun `unknown settings are warned about in a stable order, properties first and each sorted by name`() {
        val variables = linkedSetOf("OTHERLODE_ZED", "OTHERLODE_ALPHA", "OTHERLODE_MID")
        val properties = linkedSetOf("otherlode.zed", "otherlode.alpha")

        assertEquals(
            listOf(
                "otherlode: ignoring unknown system property 'otherlode.alpha' (no agent option has that name)",
                "otherlode: ignoring unknown system property 'otherlode.zed' (no agent option has that name)",
                "otherlode: ignoring unknown environment variable 'OTHERLODE_ALPHA' (no agent option has that name)",
                "otherlode: ignoring unknown environment variable 'OTHERLODE_MID' (no agent option has that name)",
                "otherlode: ignoring unknown environment variable 'OTHERLODE_ZED' (no agent option has that name)",
            ),
            warningsFrom {
                parseWithNames(
                    variables = variables,
                    properties = properties,
                    systemProperties = valued(*properties.toTypedArray()),
                )
            },
        )
    }

    @Test
    fun `an otherlode system property with no value is counted and never named, since its name may hold a value`() {
        val properties = mapOf("otherlode.auth.tokenS3CRET" to "")
        val records = recordsFrom { parseWithNames(properties = properties.keys, systemProperties = properties::get) }

        assertEquals(
            listOf(
                "otherlode: ignoring 1 system property that starts with 'otherlode.' and has no value; a -D flag may be missing " +
                    "its '=' (its name is not shown, since it may hold a value)",
            ),
            records.filter { it.level == JulLevel.WARNING }.mapNotNull { it.message },
        )
        assertTrue(records.none { it.message.orEmpty().contains("S3CRET") }, "the name was logged")
    }

    @Test
    fun `otherlode system properties with no value give one line with their count, and one with a value keeps its name`() {
        val properties = mapOf("otherlode.b" to "", "otherlode.typo" to "1", "otherlode.a" to "")

        assertEquals(
            listOf(
                "otherlode: ignoring unknown system property 'otherlode.typo' (no agent option has that name)",
                "otherlode: ignoring 2 system properties that start with 'otherlode.' and have no value; a -D flag may be missing " +
                    "its '=' (their names are not shown, since one may hold a value)",
            ),
            warningsFrom { parseWithNames(properties = properties.keys, systemProperties = properties::get) },
        )
    }

    @Test
    fun `a property name that extends an option's name is counted and never named, whatever its value`() {
        val properties = mapOf("otherlode.auth.token:abc" to "def", "otherlode.typo" to "1")
        val records = recordsFrom { parseWithNames(properties = properties.keys, systemProperties = properties::get) }

        assertEquals(
            listOf(
                "otherlode: ignoring unknown system property 'otherlode.typo' (no agent option has that name)",
                "otherlode: ignoring 1 system property that starts with an option's name and has more after it (its name is not " +
                    "shown, since it may hold a value)",
            ),
            records.filter { it.level == JulLevel.WARNING }.mapNotNull { it.message },
        )
        assertTrue(records.none { it.message.orEmpty().contains("abc") }, "part of the name was logged")
    }

    @Test
    fun `property names that extend an option's name give one line with their count`() {
        val properties = mapOf("otherlode.auth.token:abc" to "def", "otherlode.enabled.x" to "1")

        assertEquals(
            listOf(
                "otherlode: ignoring 2 system properties that start with an option's name and have more after it (their names are " +
                    "not shown, since one may hold a value)",
            ),
            warningsFrom { parseWithNames(properties = properties.keys, systemProperties = properties::get) },
        )
    }

    @Test
    fun `an environment variable name that extends an option's name is counted and never named`() {
        val records = recordsFrom { parseWithNames(variables = setOf("OTHERLODE_AUTH_TOKENabc", "OTHERLODE_TYPO")) }

        assertEquals(
            listOf(
                "otherlode: ignoring unknown environment variable 'OTHERLODE_TYPO' (no agent option has that name)",
                "otherlode: ignoring 1 environment variable that starts with an option's name and has more after it (its name is " +
                    "not shown, since it may hold a value)",
            ),
            records.filter { it.level == JulLevel.WARNING }.mapNotNull { it.message },
        )
        assertTrue(records.none { it.message.orEmpty().contains("abc") }, "part of the name was logged")
        assertEquals(
            listOf(
                "otherlode: ignoring 2 environment variables that start with an option's name and have more after it (their names " +
                    "are not shown, since one may hold a value)",
            ),
            warningsFrom { parseWithNames(variables = setOf("otherlode_auth_tokenabc", "OTHERLODE_ENABLED_X"), ignoreCase = true) },
        )
    }

    @Test
    fun `parse checks no setting names unless it is given them`() {
        assertEquals(
            emptyList(),
            warningsFrom { AgentConfig.parse(null, env = { null }, systemProperties = { null }, detectServiceName = { null }) },
        )
    }

    @Test
    fun `a name list the security policy refuses skips that half of the check with one warning`() {
        val denied: () -> Set<String> = { throw SecurityException("denied") }

        assertEquals(
            listOf(
                "otherlode: ignoring unknown system property 'otherlode.typo' (no agent option has that name)",
                "otherlode: cannot list environment variables, so unknown OTHERLODE_ variables are not checked",
            ),
            warningsFrom {
                parseWithNames(
                    properties = setOf("otherlode.typo"),
                    systemProperties = valued("otherlode.typo"),
                    environmentVariableNames = denied,
                )
            },
        )
        assertEquals(
            listOf(
                "otherlode: cannot list system properties, so unknown otherlode. properties are not checked",
                "otherlode: ignoring unknown environment variable 'OTHERLODE_TYPO' (no agent option has that name)",
            ),
            warningsFrom { parseWithNames(variables = setOf("OTHERLODE_TYPO"), systemPropertyNames = denied) },
        )
    }

    @Test
    fun `the OpenTelemetry bridge switched on with endpoints off is warned about once`() {
        assertEquals(
            listOf("otherlode: otelBridgeEnabled is true but endpointsEnabled is false, so the OpenTelemetry route bridge stays off"),
            warningsFrom { parseWithNames(agentArgs = "otelBridgeEnabled=true,endpointsEnabled=false") },
        )
        assertEquals(emptyList(), warningsFrom { parseWithNames(agentArgs = "otelBridgeEnabled=true") })
        assertEquals(emptyList(), warningsFrom { parseWithNames(agentArgs = "endpointsEnabled=false") })
        assertEquals(emptyList(), warningsFrom { parseWithNames(agentArgs = "otelBridgeEnabled=false,endpointsEnabled=false") })
    }

    @Test
    fun `the bridge warning reads the options from any source`() {
        val variables = mapOf("OTHERLODE_ENDPOINTS_ENABLED" to "false")
        val properties = mapOf("otherlode.otel.bridge.enabled" to "TRUE")

        assertEquals(
            listOf("otherlode: otelBridgeEnabled is true but endpointsEnabled is false, so the OpenTelemetry route bridge stays off"),
            warningsFrom {
                parseWithNames(
                    variables = variables.keys,
                    properties = properties.keys,
                    env = variables::get,
                    systemProperties = properties::get,
                )
            },
        )
    }

    private fun valued(vararg names: String): (String) -> String? = { name -> if (name in names) "1" else null }

    private fun parseWithNames(
        agentArgs: String? = null,
        variables: Set<String> = emptySet(),
        properties: Set<String> = emptySet(),
        env: (String) -> String? = { null },
        systemProperties: (String) -> String? = { null },
        ignoreCase: Boolean = false,
        environmentVariableNames: () -> Set<String> = { variables },
        systemPropertyNames: () -> Set<String> = { properties },
    ): AgentConfig =
        AgentConfig.parse(
            agentArgs,
            env = env,
            systemProperties = systemProperties,
            detectServiceName = { null },
            environmentVariableNames = environmentVariableNames,
            systemPropertyNames = systemPropertyNames,
            ignoreEnvironmentCase = ignoreCase,
        )

    private fun parseQuietly(
        agentArgs: String,
        env: (String) -> String? = { null },
    ): AgentConfig = AgentConfig.parse(agentArgs, env = env, systemProperties = { null }, detectServiceName = { null })

    private fun warningsFrom(block: () -> Unit): List<String> =
        recordsFrom(block).filter { it.level == JulLevel.WARNING }.mapNotNull { it.message }

    private fun errorsFrom(block: () -> Unit): List<String> =
        recordsFrom(block).filter { it.level == JulLevel.SEVERE }.mapNotNull { it.message }

    private fun recordsFrom(block: () -> Unit): List<LogRecord> {
        val records = mutableListOf<LogRecord>()
        val handler =
            object : Handler() {
                override fun publish(record: LogRecord) {
                    records.add(record)
                }

                override fun flush() {}

                override fun close() {}
            }
        val julLogger = HELD_LOGGER
        val originalLevel = julLogger.level
        julLogger.addHandler(handler)
        julLogger.level = JulLevel.ALL
        try {
            block()
        } finally {
            julLogger.removeHandler(handler)
            julLogger.level = originalLevel
        }
        return records
    }

    private companion object {
        val HELD_LOGGER: JulLogger = JulLogger.getLogger(AgentConfig::class.java.name)
    }
}
