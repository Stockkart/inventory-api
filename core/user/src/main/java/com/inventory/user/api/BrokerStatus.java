package com.inventory.user.api;

/** Where a broker is in onboarding. Only {@link #APPROVED} brokers may invite or earn. */
public enum BrokerStatus {
  /** Invite sent, no password yet. */
  INVITED,
  /** Invite accepted, awaiting admin approval; KYC may be submitted now or after approval. */
  PENDING,
  APPROVED,
  REJECTED,
  SUSPENDED
}
