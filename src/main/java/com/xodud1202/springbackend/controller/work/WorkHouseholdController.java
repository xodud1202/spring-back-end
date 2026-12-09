package com.xodud1202.springbackend.controller.work;

import com.xodud1202.springbackend.domain.work.household.HouseholdMonth;
import com.xodud1202.springbackend.service.HouseholdService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import com.xodud1202.springbackend.domain.work.household.HouseholdMethodRequest;
import com.xodud1202.springbackend.domain.work.household.HouseholdEntryRequest;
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
    @PostMapping("/methods")
    public ResponseEntity<Void> createMethod(HttpServletRequest request, @RequestBody HouseholdMethodRequest input) {
        householdService.saveMethod(resolveRequiredWorkUserNo(request), null, input);
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).build();
    }

    @PutMapping("/methods/{id}")
    public ResponseEntity<Void> updateMethod(HttpServletRequest request, @PathVariable("id") long id,
                                             @RequestBody HouseholdMethodRequest input) {
        householdService.saveMethod(resolveRequiredWorkUserNo(request), id, input);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @PostMapping("/entries")
    public ResponseEntity<Void> createEntry(HttpServletRequest request, @RequestBody HouseholdEntryRequest input) {
        householdService.saveEntry(resolveRequiredWorkUserNo(request), input);
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).build();
    }
    @DeleteMapping("/entries/{id}")
    public ResponseEntity<Void> deleteEntry(HttpServletRequest request, @PathVariable("id") long id) {
        boolean deleted = householdService.deleteEntry(resolveRequiredWorkUserNo(request), id);
        return ResponseEntity.status(deleted ? HttpStatus.NO_CONTENT : HttpStatus.NOT_FOUND)
                .cacheControl(CacheControl.noStore()).build();
    }

    @PutMapping("/entries/{id}")
    public ResponseEntity<Void> updateEntry(HttpServletRequest request, @PathVariable("id") long id,
                                             @RequestBody HouseholdEntryRequest input) {
        householdService.updateEntry(resolveRequiredWorkUserNo(request), id, input);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }
}
