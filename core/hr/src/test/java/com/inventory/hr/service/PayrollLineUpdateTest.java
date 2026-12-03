package com.inventory.hr.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.inventory.hr.domain.model.PayrollLine;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.time.Instant;
import java.util.Arrays;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.bson.Document;
import org.junit.jupiter.api.Test;

/**
 * Every field the calculator fills is written when a draft line is saved: a field added to
 * {@link PayrollLine} but left out of the update would silently never reach the database (and so
 * the payslip, the register or the finalise journal).
 */
class PayrollLineUpdateTest {

  /** Not computed: ids and keys, payment state, and the finalise freeze. */
  private static final Set<String> NOT_COMPUTED = Set.of("id", "shopId", "runId", "employeeId",
      "paymentStatus", "paymentSeq", "paymentBatchId", "paidAt", "paymentMethod",
      "paymentReference", "paymentJournalEntryId", "paidByUserId", "paymentClaimedAt",
      "frozenAt");

  @Test
  void everyComputedFieldIsSet() {
    Document set = (Document) PayrollService.lineUpdate(new PayrollLine(), Instant.EPOCH)
        .getUpdateObject().get("$set");
    Set<String> computed = Arrays.stream(PayrollLine.class.getDeclaredFields())
        .filter(f -> !Modifier.isStatic(f.getModifiers()))
        .map(Field::getName)
        .filter(n -> !NOT_COMPUTED.contains(n))
        .collect(Collectors.toCollection(TreeSet::new));
    assertEquals(computed, new TreeSet<>(set.keySet()));
  }
}
