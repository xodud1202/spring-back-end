package com.xodud1202.springbackend.service;

import com.xodud1202.springbackend.domain.work.household.HouseholdMonth;
import com.xodud1202.springbackend.mapper.CommonMapper;
import com.xodud1202.springbackend.mapper.HouseholdMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class HouseholdService {
    private static final DateTimeFormatter BILL_MONTH = DateTimeFormatter.ofPattern("uuuuMM", Locale.ROOT);
    private final HouseholdMapper mapper;
    private final CommonMapper commonMapper;

    @Transactional(readOnly = true)
    public HouseholdMonth getMonth(long owner, YearMonth month) {
        String key = month.format(BILL_MONTH);
        Map<String, String> categories = new LinkedHashMap<>();
        commonMapper.getCommonCodeList("CARD_EXP_CAT").forEach(code -> categories.put(code.getCd(), code.getCdNm()));
        return new HouseholdMonth(key, mapper.selectMethods(owner),
            mapper.selectEntries(owner, key, month.atDay(1), month.plusMonths(1).atDay(1)), categories);
    }
}
