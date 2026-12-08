package com.xodud1202.springbackend.domain.work.household;
public record HouseholdMethodRequest(String name, String type, Integer paymentDay, Integer cutoffDay, Integer monthsBefore, Integer displayOrder) {}
