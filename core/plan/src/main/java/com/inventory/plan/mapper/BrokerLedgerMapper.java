package com.inventory.plan.mapper;

import com.inventory.plan.domain.model.BrokerLedgerRow;
import com.inventory.plan.rest.dto.response.BrokerBalanceResponse;
import com.inventory.plan.rest.dto.response.BrokerEarningResponse;
import com.inventory.plan.rest.dto.response.BrokerLedgerRowResponse;
import com.inventory.plan.service.broker.BrokerBalanceService.BrokerBalance;
import com.inventory.plan.service.broker.BrokerBalanceService.EarningRow;
import org.mapstruct.Mapper;
import org.mapstruct.ReportingPolicy;

@Mapper(componentModel = "spring", unmappedTargetPolicy = ReportingPolicy.IGNORE)
public interface BrokerLedgerMapper {

  BrokerBalanceResponse toResponse(BrokerBalance balance);

  BrokerEarningResponse toResponse(EarningRow row);

  BrokerLedgerRowResponse toResponse(BrokerLedgerRow row);
}
