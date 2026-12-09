package com.inventory.user.validation;

import com.inventory.common.exception.ValidationException;
import com.inventory.user.rest.dto.request.BrokerKycRequest;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/** Input rules for broker KYC and bank details. Messages name the field, never echo its value. */
@Component
public class BrokerKycValidator {

  private static final Pattern AADHAAR = Pattern.compile("^\\d{12}$");
  private static final Pattern ACCOUNT = Pattern.compile("^\\d{9,18}$");
  private static final Pattern IFSC = Pattern.compile("^[A-Z]{4}0[A-Z0-9]{6}$");

  public void validate(BrokerKycRequest r) {
    if (r == null) {
      throw new ValidationException("Request cannot be null");
    }
    required(r.getAddress(), "Address");
    required(r.getQualification(), "Qualification");
    validateAadhaar(r.getAadhaarNumber());
    validateBank(r.getBankHolderName(), r.getBankName(), r.getBankAccountNumber(), r.getIfsc());
  }

  public void validateAadhaar(String aadhaar) {
    if (!AADHAAR.matcher(digits(aadhaar)).matches()) {
      throw new ValidationException("Aadhaar number must be exactly 12 digits");
    }
  }

  public void validateAddress(String address) {
    required(address, "Address");
  }

  public void validateQualification(String qualification) {
    required(qualification, "Qualification");
  }

  public void validateBank(String holder, String bank, String account, String ifsc) {
    required(holder, "Bank account holder name");
    required(bank, "Bank name");
    if (!ACCOUNT.matcher(digits(account)).matches()) {
      throw new ValidationException("Bank account number must be 9 to 18 digits");
    }
    if (!IFSC.matcher(ifsc(ifsc)).matches()) {
      throw new ValidationException("IFSC code is not valid");
    }
  }

  /** Strips spaces and hyphens; anything else non-numeric then fails the digit rules. */
  public static String digits(String raw) {
    return raw == null ? "" : raw.replaceAll("[\\s-]", "");
  }

  public static String ifsc(String raw) {
    return raw == null ? "" : raw.trim().toUpperCase();
  }

  private static void required(String value, String field) {
    if (value == null || value.isBlank()) {
      throw new ValidationException(field + " is required");
    }
  }
}
