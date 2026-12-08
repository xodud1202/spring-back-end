package com.xodud1202.springbackend.domain.work.household;

public record HouseholdMethod(long id, String name, String type, Integer paymentDay,
                              Integer cutoffDay, Integer monthsBefore, String activeYn) {
    public boolean hasBillingCycle() { return paymentDay != null && cutoffDay != null && monthsBefore != null; }
}
