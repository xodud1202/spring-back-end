package com.xodud1202.springbackend.domain.work.household;

import java.util.List;
import java.util.Map;

public record HouseholdMonth(String month, List<HouseholdMethod> methods,
                             List<HouseholdEntry> entries, Map<String, String> categories) {}
