package com.inventory.user.domain.model;

/** Where a broker is in onboarding. Only {@link #APPROVED} brokers may invite or earn. */
public enum BrokerStatus {
  /** Invite sent, no password yet. */
  INVITED,
  /** KYC submitted or being filled in, awaiting admin approval. */
  PENDING,
  APPROVED,
  REJECTED,
  SUSPENDED
}
