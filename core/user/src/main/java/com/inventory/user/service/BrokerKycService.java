package com.inventory.user.service;

import com.inventory.common.audit.AuditEntry;
import com.inventory.common.audit.AuditService;
import com.inventory.common.audit.AuditSource;
import com.inventory.common.audit.AuditUserType;
import com.inventory.common.exception.ValidationException;
import com.inventory.user.api.BrokerStatus;
import com.inventory.user.domain.model.BrokerUser;
import com.inventory.user.domain.repository.BrokerUserWriter;
import com.inventory.user.mapper.BrokerMapper;
import com.inventory.user.rest.dto.request.BankDetailsRequest;
import com.inventory.user.rest.dto.request.BrokerKycRequest;
import com.inventory.user.rest.dto.response.BrokerResponse;
import com.inventory.user.validation.BrokerKycValidator;
import java.time.Clock;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** A broker's first KYC and bank details submission. Plain Aadhaar and account numbers are never stored or logged. */
@Service
public class BrokerKycService {

  static final String ACTION_SUBMITTED = "BROKER_KYC_SUBMITTED";

  @Autowired
  private BrokerUserWriter brokerUserWriter;
  @Autowired
  private BrokerKycValidator validator;
  @Autowired
  private FieldCipher fieldCipher;
  @Autowired
  private AuditService auditService;
  @Autowired
  private BrokerBankChangeService bankChangeService;

  Clock clock = Clock.systemUTC();

  public BrokerResponse submit(BrokerAuthentication auth, BrokerKycRequest request) {
    BrokerUser broker = auth.broker();
    if (broker.getStatus() == BrokerStatus.APPROVED) {
      // live details change only when an admin approves the pending change
      bankChangeService.submit(auth, new BankDetailsRequest(request.getBankHolderName(), request.getBankName(),
          request.getBankAccountNumber(), request.getIfsc()));
      return BrokerMapper.toResponse(broker);
    }
    if (broker.getStatus() != BrokerStatus.PENDING) {
      throw new ValidationException("Details cannot be submitted in your current status");
    }
    validator.validate(request);
    String aadhaar = BrokerKycValidator.digits(request.getAadhaarNumber());
    String account = BrokerKycValidator.digits(request.getBankAccountNumber());
    Instant now = clock.instant();
    broker.setAddress(request.getAddress().trim());
    broker.setQualification(request.getQualification().trim());
    broker.setAadhaarCipher(fieldCipher.encrypt(aadhaar));
    broker.setAadhaarLast4(FieldCipher.last4(aadhaar));
    broker.setBankHolderName(request.getBankHolderName().trim());
    broker.setBankName(request.getBankName().trim());
    broker.setBankAccountCipher(fieldCipher.encrypt(account));
    broker.setBankAccountLast4(FieldCipher.last4(account));
    broker.setIfsc(BrokerKycValidator.ifsc(request.getIfsc()));
    broker.setKycSubmittedAt(now);
    broker.setUpdatedAt(now);
    if (!brokerUserWriter.submitKyc(broker, now)) {
      throw new ValidationException("Your status changed; reload and try again");
    }
    BrokerUser saved = broker;
    auditService.record(AuditEntry.builder()
        .actorUserId(saved.getId())
        .actorType(AuditUserType.BROKER)
        .action(ACTION_SUBMITTED)
        .targetType("BROKER_USER")
        .targetId(saved.getId())
        .source(AuditSource.BROKER_UI)
        .build());
    return BrokerMapper.toResponse(saved);
  }
}
