package com.xodud1202.springbackend.domain.work.household;

import java.time.LocalDate;

public record HouseholdEntryRequest(Long methodId, String type, LocalDate date, String description, Long amount,
                                    String billMonth, String categoryCode, boolean business, String memo) {}
