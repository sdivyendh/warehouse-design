package com.fulfilment.application.monolith.tenancy;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

@QuarkusTest
@TestProfile(TenantRequestFilterTest.StrictTenantProfile.class)
class TenantRequestFilterTest {

  @Test
  void requiresAValidTenantHeader() {
    given()
        .when()
        .get("/warehouse")
        .then()
        .statusCode(400)
        .body("code", equalTo(400))
        .body("error", equalTo("Missing required X-Tenant-ID header"));

    given()
        .header("X-Tenant-ID", "invalid tenant!")
        .when()
        .get("/warehouse")
        .then()
        .statusCode(400)
        .body(
            "error",
            equalTo(
                "X-Tenant-ID must be 1-64 letters, numbers, dots, underscores, or hyphens"));
  }

  @Test
  void rateLimitsTenantsIndependently() {
    String firstTenant = uniqueTenant("first");
    String secondTenant = uniqueTenant("second");

    given()
        .header("X-Tenant-ID", firstTenant)
        .when()
        .get("/warehouse")
        .then()
        .statusCode(200)
        .header("X-Tenant-ID", firstTenant)
        .header("RateLimit-Limit", "2")
        .header("RateLimit-Remaining", "1");

    given()
        .header("X-Tenant-ID", firstTenant)
        .when()
        .get("/warehouse")
        .then()
        .statusCode(200)
        .header("RateLimit-Remaining", "0");

    given()
        .header("X-Tenant-ID", firstTenant)
        .when()
        .get("/warehouse")
        .then()
        .statusCode(429)
        .header("RateLimit-Limit", "2")
        .header("RateLimit-Remaining", "0")
        .header("Retry-After", "3600")
        .body("code", equalTo(429));

    given()
        .header("X-Tenant-ID", secondTenant)
        .when()
        .get("/warehouse")
        .then()
        .statusCode(200)
        .header("RateLimit-Remaining", "1");
  }

  private String uniqueTenant(String prefix) {
    return prefix + "-" + UUID.randomUUID();
  }

  public static class StrictTenantProfile implements QuarkusTestProfile {

    @Override
    public Map<String, String> getConfigOverrides() {
      return Map.of(
          "app.tenant.required", "true",
          "app.rate-limit.requests", "2",
          "app.rate-limit.window", "PT1H");
    }
  }
}
