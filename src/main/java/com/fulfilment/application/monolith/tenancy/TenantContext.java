package com.fulfilment.application.monolith.tenancy;

import jakarta.enterprise.context.RequestScoped;

/** Provides the validated tenant identifier for the request currently being handled. */
@RequestScoped
public class TenantContext {

  private String tenantId;

  public String tenantId() {
    if (tenantId == null) {
      throw new IllegalStateException("The tenant context has not been initialized");
    }
    return tenantId;
  }

  void initialize(String tenantId) {
    this.tenantId = tenantId;
  }
}
