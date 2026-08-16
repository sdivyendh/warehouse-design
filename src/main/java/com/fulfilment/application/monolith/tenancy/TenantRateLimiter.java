package com.fulfilment.application.monolith.tenancy;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import org.eclipse.microprofile.config.inject.ConfigProperty;

/** An in-memory, per-tenant sliding-window rate limiter. */
@ApplicationScoped
public class TenantRateLimiter {

  private static final int CLEANUP_INTERVAL = 256;

  private final int requestLimit;
  private final long windowMillis;
  private final LongSupplier currentTimeMillis;
  private final Map<String, RequestWindow> windows = new ConcurrentHashMap<>();
  private final AtomicLong requestCounter = new AtomicLong();

  @Inject
  TenantRateLimiter(
      @ConfigProperty(name = "app.rate-limit.requests", defaultValue = "100") int requestLimit,
      @ConfigProperty(name = "app.rate-limit.window", defaultValue = "PT1M") Duration window) {
    this(requestLimit, window, System::currentTimeMillis);
  }

  TenantRateLimiter(int requestLimit, Duration window, LongSupplier currentTimeMillis) {
    if (requestLimit < 1) {
      throw new IllegalArgumentException("app.rate-limit.requests must be greater than zero");
    }
    if (window == null || window.isZero() || window.isNegative()) {
      throw new IllegalArgumentException("app.rate-limit.window must be greater than zero");
    }
    this.requestLimit = requestLimit;
    this.windowMillis = window.toMillis();
    if (windowMillis < 1) {
      throw new IllegalArgumentException("app.rate-limit.window must be at least one millisecond");
    }
    this.currentTimeMillis = currentTimeMillis;
  }

  public Decision acquire(String tenantId) {
    long now = currentTimeMillis.getAsLong();
    Decision[] result = new Decision[1];
    windows.compute(
        tenantId,
        (ignored, existingWindow) -> {
          RequestWindow window = existingWindow == null ? new RequestWindow() : existingWindow;
          long cutoff = now - windowMillis;
          while (!window.timestamps.isEmpty() && window.timestamps.peekFirst() <= cutoff) {
            window.timestamps.removeFirst();
          }

          if (window.timestamps.size() >= requestLimit) {
            long retryAfterMillis = window.timestamps.peekFirst() + windowMillis - now;
            result[0] = Decision.rejected(requestLimit, toSecondsRoundedUp(retryAfterMillis));
          } else {
            window.timestamps.addLast(now);
            result[0] = Decision.allowed(requestLimit, requestLimit - window.timestamps.size());
          }
          window.lastAccess = now;
          return window;
        });

    if (requestCounter.incrementAndGet() % CLEANUP_INTERVAL == 0) {
      removeIdleWindows(now);
    }
    return result[0];
  }

  private void removeIdleWindows(long now) {
    long idleCutoff = now - windowMillis;
    windows.forEach(
        (tenantId, ignored) ->
            windows.computeIfPresent(
                tenantId,
                (key, currentWindow) ->
                    currentWindow.lastAccess <= idleCutoff ? null : currentWindow));
  }

  private long toSecondsRoundedUp(long millis) {
    return Math.max(1, (millis + 999) / 1000);
  }

  private static final class RequestWindow {
    private final Deque<Long> timestamps = new ArrayDeque<>();
    private long lastAccess;
  }

  public record Decision(boolean allowed, int limit, int remaining, long retryAfterSeconds) {

    static Decision allowed(int limit, int remaining) {
      return new Decision(true, limit, remaining, 0);
    }

    static Decision rejected(int limit, long retryAfterSeconds) {
      return new Decision(false, limit, 0, retryAfterSeconds);
    }
  }
}
