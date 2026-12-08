package com.xodud1202.springbackend.controller.work;

import com.xodud1202.springbackend.domain.work.household.HouseholdMonth;
import com.xodud1202.springbackend.service.HouseholdService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.YearMonth;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/work/household")
public class WorkHouseholdController extends WorkControllerSupport {
    private final HouseholdService householdService;

    @GetMapping
    public ResponseEntity<HouseholdMonth> getMonth(HttpServletRequest request, @RequestParam("month") String month) {
        long owner = resolveRequiredWorkUserNo(request);
        if (!month.matches("[1-9][0-9]{3}(0[1-9]|1[0-2])") || month.equals("999912")) {
            throw new IllegalArgumentException("조회 월은 YYYYMM 형식이어야 합니다.");
        }
        YearMonth selected = YearMonth.of(Integer.parseInt(month.substring(0, 4)), Integer.parseInt(month.substring(4)));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(householdService.getMonth(owner, selected));
    }
}
