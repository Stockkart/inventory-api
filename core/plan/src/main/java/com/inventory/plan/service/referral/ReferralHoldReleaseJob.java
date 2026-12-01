package com.inventory.plan.service.referral;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Credits referral rewards whose hold has ended, once a day at 00:30 IST by default, so a reward
 * reaches the wallet within 24 hours of its hold ending (the Referrals page promises that). Off by
 * default: a credited reward must be reversible by a refund first (§27.1). Safe on several
 * instances: each reward is claimed with a conditional write.
 */
@Slf4j
@Component
public class ReferralHoldReleaseJob {

  static final int BATCH = 200;
  /** Pages per run at most, so one run cannot loop forever when every credit keeps failing. */
  static final int MAX_PAGES = 50;

  @Autowired
  private ReferralRewardService rewardService;

  @Value("${referral.hold-release.enabled:false}")
  boolean enabled;

  @Scheduled(cron = "${referral.hold-release.cron:0 30 0 * * *}",
      zone = "${referral.hold-release.zone:Asia/Kolkata}")
  public void run() {
    if (!enabled) {
      return;
    }
    try {
      int credited = 0;
      for (int page = 0; page < MAX_PAGES; page++) {
        ReferralRewardService.ReleaseRun run = rewardService.releaseDuePage(BATCH);
        credited += run.credited();
        if (run.seen() < BATCH) {
          break;
        }
      }
      if (credited > 0) {
        log.info("Credited {} referral reward(s)", credited);
      }
    } catch (RuntimeException e) {
      log.warn("Referral hold release failed: {}", e.getMessage(), e);
    }
  }
}
