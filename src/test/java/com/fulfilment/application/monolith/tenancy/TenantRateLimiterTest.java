package com.fulfilment.application.monolith.tenancy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class TenantRateLimiterTest {

  @Test
  void limitsEachTenantIndependentlyAndAllowsRequestsAfterTheWindow() {
    AtomicLong time = new AtomicLong(1_000);
    TenantRateLimiter limiter = new TenantRateLimiter(2, Duration.ofSeconds(10), time::get);

    assertEquals(1, limiter.acquire("tenant-a").remaining());
    assertEquals(0, limiter.acquire("tenant-a").remaining());

    TenantRateLimiter.Decision rejected = limiter.acquire("tenant-a");
    assertFalse(rejected.allowed());
    assertEquals(10, rejected.retryAfterSeconds());

    assertTrue(limiter.acquire("tenant-b").allowed());

    time.addAndGet(10_000);
    TenantRateLimiter.Decision renewed = limiter.acquire("tenant-a");
    assertTrue(renewed.allowed());
    assertEquals(1, renewed.remaining());
  }

  @Test
  void roundsRetryAfterUpToAWholeSecond() {
    AtomicLong time = new AtomicLong(0);
    TenantRateLimiter limiter = new TenantRateLimiter(1, Duration.ofMillis(1_500), time::get);
    limiter.acquire("tenant");

    time.set(501);

    assertEquals(1, limiter.acquire("tenant").retryAfterSeconds());
  }

  @Test
  void rejectsInvalidConfiguration() {
    assertThrows(
        IllegalArgumentException.class,
        () -> new TenantRateLimiter(0, Duration.ofSeconds(1), System::currentTimeMillis));
    assertThrows(
        IllegalArgumentException.class,
        () -> new TenantRateLimiter(1, Duration.ZERO, System::currentTimeMillis));
    assertThrows(
        IllegalArgumentException.class,
        () -> new TenantRateLimiter(1, Duration.ofNanos(1), System::currentTimeMillis));
  }

  @Test
  void enforcesTheLimitUnderConcurrentRequests() {
    TenantRateLimiter limiter = new TenantRateLimiter(10, Duration.ofMinutes(1), () -> 1_000L);

    long allowed =
        IntStream.range(0, 100)
            .parallel()
            .mapToObj(ignored -> limiter.acquire("shared-tenant"))
            .filter(TenantRateLimiter.Decision::allowed)
            .count();

    assertEquals(10, allowed);
  }
}
