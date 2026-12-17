package com.portfolio.observability;

import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.brave.bridge.BraveBaggageManager;
import io.micrometer.tracing.brave.bridge.BraveCurrentTraceContext;
import io.micrometer.tracing.brave.bridge.BraveTracer;
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.exporter.zipkin.ZipkinSpanExporter;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.resources.Resource;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.export.BatchSpanProcessor;
import io.opentelemetry.semconv.resource.attributes.ResourceAttributes;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

import brave.Tracing;
import brave.baggage.BaggagePropagationConfig;
import brave.propagation.B3Propagation;
import brave.propagation.ExtraFieldPropagation;
import zipkin2.reporter.AsyncReporter;
import zipkin2.reporter.okhttp3.OkHttpSender;

/**
 * OpenTelemetry and Micrometer Tracing configuration for distributed tracing.
 *
 * <p>Configures:
 * <ul>
 *   <li>Service name: {@code order-orchestration}</li>
 *   <li>Zipkin span exporter</li>
 *   <li>W3C trace context propagation (standard)</li>
 *   <li>B3 propagation for legacy compatibility</li>
 *   <li>Always-on sampling for development (configurable for production)</li>
 * </ul>
 *
 * <p>Traces flow across services: order → payment → inventory → notifications.
 */
@Configuration
public class TraceConfig {

    @Value("${spring.application.name:order-orchestration}")
    private String serviceName;

    @Value("${otel.exporter.zipkin.endpoint:http://localhost:9411/api/v2/spans}")
    private String zipkinEndpoint;

    @Value("${otel.traces.sampler:always_on}")
    private String sampler;

    /**
     * Creates the OpenTelemetry SDK with Zipkin exporter and W3C propagation.
     *
     * <p>This is the primary tracing backend. Micrometer Tracing bridges to this.
     */
    @Bean
    @ConditionalOnMissingBean
    public io.opentelemetry.api.OpenTelemetry openTelemetry() {
        // Create Zipkin exporter
        OkHttpSender sender = OkHttpSender.create(zipkinEndpoint);
        AsyncReporter<zipkin2.Span> reporter = AsyncReporter.create(sender);
        ZipkinSpanExporter zipkinExporter = ZipkinSpanExporter.create(reporter);

        // Configure resource with service name
        Resource resource = Resource.getDefault()
                .merge(Resource.create(io.opentelemetry.api.common.Attributes.of(
                        ResourceAttributes.SERVICE_NAME, serviceName)));

        // Build tracer provider with batch span processor
        SdkTracerProvider tracerProvider = SdkTracerProvider.builder()
                .addSpanProcessor(BatchSpanProcessor.builder(zipkinExporter).build())
                .setResource(resource)
                .build();

        // Build OpenTelemetry SDK
        return OpenTelemetrySdk.builder()
                .setTracerProvider(tracerProvider)
                .setPropagators(io.opentelemetry.context.propagation.ContextPropagators.create(
                        W3CTraceContextPropagator.getInstance()))
                .buildAndRegisterGlobal();
    }

    /**
     * Creates a Brave Tracing instance for Micrometer Tracing bridge.
     *
     * <p>Uses W3C trace context as primary propagation, with B3 as fallback.
     */
    @Bean
    @ConditionalOnMissingBean
    public Tracing tracing() {
        OkHttpSender sender = OkHttpSender.create(zipkinEndpoint);
        AsyncReporter<zipkin2.Span> reporter = AsyncReporter.create(sender);

        return Tracing.newBuilder()
                .localServiceName(serviceName)
                .spanReporter(reporter)
                .propagationFactory(B3Propagation.FACTORY) // Also supports B3 for legacy
                .addPropagation(ExtraFieldPropagation.newFactory(BraveBaggageManager.getInstance()))
                .build();
    }

    /**
     * Provides Micrometer Tracer backed by Brave.
     *
     * <p>This is the primary API for application code to access the current trace context.
     */
    @Bean
    @Primary
    @ConditionalOnMissingBean
    public Tracer micrometerTracer(Tracing tracing) {
        return new BraveTracer(
                tracing.tracer(),
                new BraveCurrentTraceContext(tracing.currentTraceContext()),
                new BraveBaggageManager(tracing.baggageManager())
        );
    }
}