package com.fulfilment.application.monolith.tenancy;

import jakarta.annotation.Priority;
import jakarta.inject.Inject;
import jakarta.ws.rs.Priorities;
import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.container.ContainerRequestFilter;
import jakarta.ws.rs.container.ContainerResponseContext;
import jakarta.ws.rs.container.ContainerResponseFilter;
import jakarta.ws.rs.container.PreMatching;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.Provider;
import java.io.IOException;
import java.util.List;
import java.util.regex.Pattern;
import org.eclipse.microprofile.config.inject.ConfigProperty;

/** Validates the tenant header and applies a rate-limit bucket dedicated to that tenant. */
@Provider
@PreMatching
@Priority(Priorities.AUTHENTICATION)
public class TenantRequestFilter implements ContainerRequestFilter, ContainerResponseFilter {

  private static final Pattern VALID_TENANT_ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,63}");
  private static final String DECISION_PROPERTY = TenantRequestFilter.class.getName() + ".decision";
  private static final String TENANT_PROPERTY = TenantRequestFilter.class.getName() + ".tenant";

  @Inject TenantRateLimiter rateLimiter;
  @Inject TenantContext tenantContext;

  @ConfigProperty(name = "app.tenant.header-name", defaultValue = "X-Tenant-ID")
  String tenantHeader;

  @ConfigProperty(name = "app.tenant.required", defaultValue = "true")
  boolean tenantRequired;

  @Override
  public void filter(ContainerRequestContext requestContext) throws IOException {
    List<String> tenantHeaders =
        requestContext.getHeaders().entrySet().stream()
            .filter(header -> header.getKey().equalsIgnoreCase(tenantHeader))
            .flatMap(header -> header.getValue().stream())
            .toList();
    if (tenantHeaders.isEmpty()) {
      if (tenantRequired) {
        abort(
            requestContext,
            Response.Status.BAD_REQUEST,
            "Missing required " + tenantHeader + " header");
      }
      return;
    }
    if (tenantHeaders.size() != 1) {
      abort(
          requestContext,
          Response.Status.BAD_REQUEST,
          tenantHeader + " must be supplied exactly once");
      return;
    }

    String tenantId = tenantHeaders.get(0).trim();
    if (!VALID_TENANT_ID.matcher(tenantId).matches()) {
      abort(
          requestContext,
          Response.Status.BAD_REQUEST,
          tenantHeader + " must be 1-64 letters, numbers, dots, underscores, or hyphens");
      return;
    }

    tenantContext.initialize(tenantId);
    TenantRateLimiter.Decision decision = rateLimiter.acquire(tenantId);
    requestContext.setProperty(TENANT_PROPERTY, tenantId);
    requestContext.setProperty(DECISION_PROPERTY, decision);
    if (!decision.allowed()) {
      requestContext.abortWith(
          Response.status(Response.Status.TOO_MANY_REQUESTS)
              .type(MediaType.APPLICATION_JSON_TYPE)
              .header("Retry-After", decision.retryAfterSeconds())
              .entity(new ErrorResponse(429, "Rate limit exceeded for tenant"))
              .build());
    }
  }

  @Override
  public void filter(
      ContainerRequestContext requestContext, ContainerResponseContext responseContext) {
    Object decisionValue = requestContext.getProperty(DECISION_PROPERTY);
    if (!(decisionValue instanceof TenantRateLimiter.Decision decision)) {
      return;
    }
    responseContext.getHeaders().putSingle("RateLimit-Limit", decision.limit());
    responseContext.getHeaders().putSingle("RateLimit-Remaining", decision.remaining());
    responseContext.getHeaders().putSingle("X-Tenant-ID", requestContext.getProperty(TENANT_PROPERTY));
  }

  private void abort(
      ContainerRequestContext requestContext, Response.Status status, String errorMessage) {
    requestContext.abortWith(
        Response.status(status)
            .type(MediaType.APPLICATION_JSON_TYPE)
            .entity(new ErrorResponse(status.getStatusCode(), errorMessage))
            .build());
  }

  public record ErrorResponse(int code, String error) {}
}
