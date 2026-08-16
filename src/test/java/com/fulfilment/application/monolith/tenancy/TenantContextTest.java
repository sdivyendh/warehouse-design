package com.fulfilment.application.monolith.tenancy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class TenantContextTest {

  @Test
  void exposesOnlyAnInitializedTenant() {
    TenantContext context = new TenantContext();
    assertThrows(IllegalStateException.class, context::tenantId);

    context.initialize("tenant-a");

    assertEquals("tenant-a", context.tenantId());
  }
}
