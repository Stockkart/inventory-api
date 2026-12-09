package com.inventory.plan.mapper;

import com.inventory.plan.domain.model.BrokerWithdrawal;
import com.inventory.plan.rest.dto.response.BrokerWithdrawalResponse;
import org.mapstruct.Mapper;
import org.mapstruct.ReportingPolicy;

@Mapper(componentModel = "spring", unmappedTargetPolicy = ReportingPolicy.IGNORE)
public interface BrokerWithdrawalMapper {

  BrokerWithdrawalResponse toResponse(BrokerWithdrawal withdrawal);
}
