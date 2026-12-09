package com.xodud1202.springbackend.domain.work.household;

import java.time.LocalDate;

public record HouseholdEntry(long id, long methodId, String type, LocalDate date,
                             String description, long amount, String billMonth,
                             String categoryCode, String businessYn, String memo) {}
