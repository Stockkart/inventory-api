package com.inventory.product.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.inventory.common.exception.BaseException;
import com.inventory.common.exception.ValidationException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class PhoneScannerServiceTest {

  @Test
  void barcodesAreTrimmedPrintableAndAtMost64Characters() {
    assertThat(PhoneScannerService.cleanBarcode("  8901262010016\n")).isEqualTo("8901262010016");
    assertThat(PhoneScannerService.cleanBarcode("ABC-123 /x")).isEqualTo("ABC-123 /x");
    assertThat(PhoneScannerService.cleanBarcode("x".repeat(64))).hasSize(64);
    for (String bad : new String[] {null, "", "   ", "x".repeat(65), "89\u000112", "चाय"}) {
      assertThatThrownBy(() -> PhoneScannerService.cleanBarcode(bad)).isInstanceOf(ValidationException.class);
    }
  }

  @Test
  void theHashIsSha256HexAndNeverTheSecret() {
    String hash = PhoneScannerService.hash("secret");
    assertThat(hash).hasSize(64).isEqualTo("2bb80d537b1da3e38bd30361aa855686bde0eacd7162fef6a25fe97bf527a25b");
  }

  @Test
  void claimsAreLimitedPerIpAndScansPerPhoneEachMinute() {
    PhoneScannerRateLimiter limiter = new PhoneScannerRateLimiter();
    limiter.clock = Clock.fixed(Instant.parse("2026-12-20T04:00:10Z"), ZoneOffset.UTC);
    for (int i = 0; i < PhoneScannerRateLimiter.MAX_CLAIMS_PER_MINUTE; i++) {
      limiter.checkClaim("1.1.1.1");
    }
    assertThatThrownBy(() -> limiter.checkClaim("1.1.1.1")).isInstanceOf(BaseException.class);
    limiter.checkClaim("2.2.2.2");
    for (int i = 0; i < PhoneScannerRateLimiter.MAX_SCANS_PER_MINUTE; i++) {
      limiter.checkScan("phone-a");
    }
    assertThatThrownBy(() -> limiter.checkScan("phone-a")).isInstanceOf(BaseException.class);
    limiter.checkStatus("phone-a");

    limiter.clock = Clock.fixed(Instant.parse("2026-12-20T04:01:00Z"), ZoneOffset.UTC);
    limiter.checkClaim("1.1.1.1");
    limiter.checkScan("phone-a");
  }
}
