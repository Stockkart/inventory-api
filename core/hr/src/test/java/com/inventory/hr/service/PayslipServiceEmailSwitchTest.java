package com.inventory.hr.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.inventory.common.exception.ValidationException;
import com.inventory.hr.domain.model.enums.HrPermission;
import com.inventory.hr.rest.dto.request.EmailPayslipsRequest;
import com.inventory.notifications.api.Messaging;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class PayslipServiceEmailSwitchTest {

  @Mock private HrPermissionGuard guard;
  @Mock private Messaging messagingService;
  @InjectMocks private PayslipService service;

  @Test
  void payslipEmailOffRefused() {
    service.payslipEmailEnabled = false;
    EmailPayslipsRequest request = new EmailPayslipsRequest();
    request.getLineIds().add("l1");

    ValidationException e =
        assertThrows(ValidationException.class, () -> service.email("u1", "s1", "r1", request));

    assertEquals("Payslip email is off", e.getMessage());
    verify(guard).require("u1", "s1", HrPermission.RUN_PAYROLL);
    verify(messagingService, never()).enqueueTemplateEmails(any(), any());
    verifyNoInteractions(messagingService);
  }
}
