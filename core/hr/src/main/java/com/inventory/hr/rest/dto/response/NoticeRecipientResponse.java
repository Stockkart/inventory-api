package com.inventory.hr.rest.dto.response;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * One employee a notice can go to ({@code GET /hr/notices/recipients}) or went to ({@code GET
 * /hr/notices/{id}}, with {@code read}). Name and code only: no phone, e-mail or pay.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class NoticeRecipientResponse {
  private String employeeId;
  private String code;
  private String name;
  private String designation;
  /** Whether they opened the notice; false in the recipients picker. */
  private boolean read;
}
