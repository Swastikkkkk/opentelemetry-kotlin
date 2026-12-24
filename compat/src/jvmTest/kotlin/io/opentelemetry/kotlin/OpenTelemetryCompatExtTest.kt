package io.opentelemetry.kotlin

import io.opentelemetry.kotlin.aliases.OtelJavaOpenTelemetry
import io.opentelemetry.kotlin.aliases.OtelJavaSdkLoggerProvider
import io.opentelemetry.kotlin.aliases.OtelJavaSdkMeterProvider
import io.opentelemetry.kotlin.aliases.OtelJavaSdkTracerProvider
import io.opentelemetry.kotlin.framework.SdkTracker
import io.opentelemetry.kotlin.metrics.OtelJavaMeterProviderAdapter
import io.opentelemetry.kotlin.tracing.OtelJavaTracerProviderAdapter
import org.junit.Test
import kotlin.test.AfterTest
import kotlin.test.assertIs
import kotlin.test.assertSame

internal class OpenTelemetryCompatExtTest {

    private val sdks = SdkTracker()

    @AfterTest
    fun tearDown() = sdks.shutdownAll()

    @Test
    fun `toOtelJavaApi returns noop when called on noop instance`() {
        val noopKotlinInstance = NoopOpenTelemetry
        val result = noopKotlinInstance.toOtelJavaApi()
        assertSame(OtelJavaOpenTelemetry.noop(), result)
    }

    @Test
    fun `toOtelJavaApi returns the Java SDK providers a compat SDK delegates to`() {
        val otel = createCompatOpenTelemetry().also(sdks::track)
        val javaApi = otel.toOtelJavaApi()

        assertSame(javaApi, otel.toOtelJavaApi())
        assertIs<OtelJavaSdkTracerProvider>(javaApi.tracerProvider)
        assertIs<OtelJavaSdkLoggerProvider>(javaApi.logsBridge)
        assertIs<OtelJavaSdkMeterProvider>(javaApi.meterProvider)
    }

    @Test
    fun `toOtelJavaApi wraps an SDK that does not delegate to opentelemetry-java`() {
        val otel = object : OpenTelemetry by NoopOpenTelemetry {}
        val javaApi = otel.toOtelJavaApi()

        assertIs<OtelJavaTracerProviderAdapter>(javaApi.tracerProvider)
        assertIs<OtelJavaMeterProviderAdapter>(javaApi.meterProvider)
    }
}
