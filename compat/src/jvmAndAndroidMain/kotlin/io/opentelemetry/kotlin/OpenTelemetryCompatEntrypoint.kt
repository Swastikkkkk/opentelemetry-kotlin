package io.opentelemetry.kotlin

import io.opentelemetry.kotlin.aliases.OtelJavaContextPropagators
import io.opentelemetry.kotlin.aliases.OtelJavaOpenTelemetry
import io.opentelemetry.kotlin.behavior.OpenTelemetryBehavior
import io.opentelemetry.kotlin.behavior.toMinimumSdkErrorSeverity
import io.opentelemetry.kotlin.error.SdkError
import io.opentelemetry.kotlin.error.SdkErrorSeverity
import io.opentelemetry.kotlin.error.guard
import io.opentelemetry.kotlin.error.reportError
import io.opentelemetry.kotlin.init.CompatOpenTelemetryConfig
import io.opentelemetry.kotlin.init.CompatSdkConfigFactory
import io.opentelemetry.kotlin.init.OpenTelemetryConfigDsl
import io.opentelemetry.kotlin.init.defaultCompatBehaviorReader
import io.opentelemetry.kotlin.logging.LoggerProvider
import io.opentelemetry.kotlin.logging.LoggerProviderAdapter
import io.opentelemetry.kotlin.metrics.MeterProvider
import io.opentelemetry.kotlin.metrics.MeterProviderAdapter
import io.opentelemetry.kotlin.propagation.TextMapPropagator
import io.opentelemetry.kotlin.propagation.toOtelJavaTextMapPropagator
import io.opentelemetry.kotlin.tracing.TracerProvider
import io.opentelemetry.kotlin.tracing.TracerProviderAdapter

/**
 * Constructs an [OpenTelemetrySdk] instance that exposes OpenTelemetry as a Kotlin API. The SDK is
 * configured entirely via the Kotlin DSL. Under the hood all calls to the Kotlin API will be
 * delegated to an OpenTelemetry Java SDK implementation that this SDK will construct internally.
 *
 * The caller owns the returned instance and should call [OpenTelemetrySdk.shutdown] when telemetry
 * is no longer needed.
 *
 * It's not possible to obtain a reference to the Java API using this function. If this is a
 * requirement because you have existing instrumentation, it's recommended to call
 * [toOtelKotlinApi] instead.
 */
@ExperimentalApi
public fun createCompatOpenTelemetry(
    config: (OpenTelemetryConfigDsl.() -> Unit)? = null
): OpenTelemetrySdk {
    val cfg = CompatOpenTelemetryConfig()
    if (config != null) {
        cfg.sdkErrorHandler.guard("Failed to apply OpenTelemetry config, continuing with partial config") {
            cfg.config()
        }
    }
    val clock = cfg.clock
    if (cfg.contextConfigured) {
        cfg.sdkErrorHandler.reportError(
            SdkError.ApiMisuse(
                api = "OpenTelemetryConfigDsl.context",
                message = "Context configuration is ignored in compat mode. The current context is stored in " +
                    "opentelemetry-java's ContextStorage.",
                severity = SdkErrorSeverity.WARNING,
            )
        )
    }
    val behavior = defaultCompatBehaviorReader(
        sdkErrorHandler = cfg.sdkErrorHandler,
        declarativeConfigReader = cfg.declarativeConfigReader,
    ).read(configFilePath = cfg.configFilePath, dsl = cfg::toBehavior)

    cfg.minimumErrorSeverity = (behavior.logLevel ?: OpenTelemetryBehavior.DEFAULT_LOG_LEVEL).toMinimumSdkErrorSeverity()

    // Disabling the SDK has no effect on propagators, so resolve the propagator first.
    val propagator = cfg.createPropagator(behavior.propagator)
    if (behavior.disabled == true) {
        return disabledOpenTelemetrySdk(propagator.takeIf { behavior.propagator != null })
    }

    // configFactory is legacy - use behavior to control SDK functionality instead
    val configFactory = CompatSdkConfigFactory(cfg, behavior, clock)
    val tracerProvider = configFactory.buildTracerProvider()
    val loggerProvider = configFactory.buildLoggerProvider()
    val meterProvider = configFactory.buildMeterProvider()

    // claim process-wide state last, so that a failure earlier in init doesn't leave it claimed.
    val processWideState = claimCompatProcessWideState("createCompatOpenTelemetry", cfg.sdkErrorHandler)
    return CompatOpenTelemetryImpl(
        tracerProvider = tracerProvider,
        loggerProvider = loggerProvider,
        meterProvider = meterProvider,
        clock = clock,
        propagator = propagator,
        sdkErrorHandler = cfg.sdkErrorHandler,
        otelJavaApi = otelJavaApiOf(tracerProvider, loggerProvider, meterProvider, propagator),
        processWideState = processWideState,
        timeoutMs = cfg.shutdownTimeoutMs,
    )
}

/**
 * Returns an opentelemetry-java API backed by the Java SDK providers that the compat providers
 * delegate to, or null if a provider doesn't wrap a Java provider.
 */
private fun otelJavaApiOf(
    tracerProvider: TracerProvider,
    loggerProvider: LoggerProvider,
    meterProvider: MeterProvider,
    propagator: TextMapPropagator,
): OtelJavaOpenTelemetry? {
    val javaTracerProvider = (tracerProvider as? TracerProviderAdapter)?.tracerProvider ?: return null
    val javaLoggerProvider = (loggerProvider as? LoggerProviderAdapter)?.impl ?: return null
    val javaMeterProvider = (meterProvider as? MeterProviderAdapter)?.impl ?: return null
    return OtelJavaOpenTelemetrySdk(
        javaTracerProvider,
        javaLoggerProvider,
        javaMeterProvider,
        OtelJavaContextPropagators.create(propagator.toOtelJavaTextMapPropagator()),
    )
}
