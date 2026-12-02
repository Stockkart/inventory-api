package com.inventory.plan.service.referral;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.support.CronExpression;

@ExtendWith(MockitoExtension.class)
class ReferralHoldReleaseJobTest {

  @Mock private ReferralRewardService rewardService;

  @InjectMocks
  private ReferralHoldReleaseJob job;

  @Test
  void doesNothingWhileDisabled() {
    job.enabled = false;
    job.run();

    verifyNoInteractions(rewardService);
  }

  @Test
  void releasesWhenEnabledAndSwallowsFailures() {
    job.enabled = true;
    when(rewardService.releaseDuePage(anyInt())).thenThrow(new IllegalStateException("db down"));

    job.run();

    verify(rewardService).releaseDuePage(ReferralHoldReleaseJob.BATCH);
  }

  @Test
  void keepsReleasingUntilAShortPage() {
    job.enabled = true;
    when(rewardService.releaseDuePage(ReferralHoldReleaseJob.BATCH)).thenReturn(
        new ReferralRewardService.ReleaseRun(ReferralHoldReleaseJob.BATCH, 200),
        new ReferralRewardService.ReleaseRun(ReferralHoldReleaseJob.BATCH, 199),
        new ReferralRewardService.ReleaseRun(7, 7));

    job.run();

    verify(rewardService, times(3)).releaseDuePage(ReferralHoldReleaseJob.BATCH);
  }

  @Test
  void runsDailyAtHalfPastMidnightIndiaTime() throws NoSuchMethodException {
    Scheduled schedule = ReferralHoldReleaseJob.class.getMethod("run").getAnnotation(Scheduled.class);
    assertThat(schedule.cron()).isEqualTo("${referral.hold-release.cron:0 30 0 * * *}");
    assertThat(schedule.zone()).isEqualTo("${referral.hold-release.zone:Asia/Kolkata}");

    ZoneId ist = ZoneId.of("Asia/Kolkata");
    CronExpression cron = CronExpression.parse("0 30 0 * * *");
    // a hold ending just after a run waits for the next one, still inside 24 hours
    ZonedDateTime holdEnds = ZonedDateTime.of(2026, 12, 1, 0, 30, 1, 0, ist);
    assertThat(cron.next(holdEnds)).isEqualTo(ZonedDateTime.of(2026, 12, 2, 0, 30, 0, 0, ist));
    assertThat(cron.next(ZonedDateTime.of(2026, 12, 1, 23, 59, 0, 0, ist)))
        .isEqualTo(ZonedDateTime.of(2026, 12, 2, 0, 30, 0, 0, ist));
  }
}
