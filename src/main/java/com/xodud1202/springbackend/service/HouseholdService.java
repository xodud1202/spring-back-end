package com.xodud1202.springbackend.service;

import com.xodud1202.springbackend.domain.work.household.HouseholdEntry;
import com.xodud1202.springbackend.domain.work.household.HouseholdMonth;
import com.xodud1202.springbackend.domain.work.household.HouseholdMethodRequest;
import com.xodud1202.springbackend.domain.work.household.HouseholdEntryRequest;
import com.xodud1202.springbackend.domain.work.household.HouseholdMethod;
import org.springframework.dao.DuplicateKeyException;
import com.xodud1202.springbackend.mapper.CommonMapper;
import com.xodud1202.springbackend.mapper.HouseholdMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.YearMonth;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Set;
import java.util.Objects;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class HouseholdService {
    private static final DateTimeFormatter BILL_MONTH = DateTimeFormatter.ofPattern("uuuuMM", Locale.ROOT);
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final Set<String> METHODS = Set.of("CREDIT", "CHECK", "HIPASS", "TRANSFER", "CASH");
    private static final Set<String> TYPES = Set.of("EXPENSE", "REFUND", "INCOME", "CARD_PAYMENT");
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
    @Transactional
    public void saveMethod(long owner, Long id, HouseholdMethodRequest input) {
        if (input == null || input.name() == null || input.name().isBlank() || input.name().strip().length() > 100
                || input.type() == null || !METHODS.contains(input.type())) {
            throw new IllegalArgumentException("결제수단 이름과 종류를 확인해 주세요.");
        }
        if (input.displayOrder() != null && input.displayOrder() < 0) { throw new IllegalArgumentException("표시 순서는 0 이상이어야 합니다."); }
        boolean billed = input.paymentDay() != null || input.cutoffDay() != null || input.monthsBefore() != null;
        if (billed && (!validDay(input.paymentDay()) || !validDay(input.cutoffDay())
                || input.monthsBefore() == null || input.monthsBefore() < 0 || input.monthsBefore() > 1)) {
            throw new IllegalArgumentException("결제일, 사용 마감일, 마감월을 모두 확인해 주세요.");
        }
        if ((input.type().equals("CREDIT") || input.type().equals("HIPASS")) && !billed) {
            throw new IllegalArgumentException("후불 결제수단은 청구 설정이 필요합니다.");
        }
        if (billed && (input.type().equals("TRANSFER") || input.type().equals("CASH"))) {
            throw new IllegalArgumentException("현금과 계좌이체에는 청구 설정을 넣지 않습니다.");
        }
        var method = new HouseholdMethodRequest(input.name().strip(), input.type(), input.paymentDay(), input.cutoffDay(), input.monthsBefore(), input.displayOrder());
        try {
            if (id == null) mapper.insertMethod(owner, method);
            else {
                var previous = mapper.selectMethod(owner, id);
                if (previous == null) throw new IllegalArgumentException("수정할 결제수단을 찾을 수 없습니다.");
                if (!previous.type().equals(method.type())) throw new IllegalArgumentException("등록한 결제수단의 종류는 바꿀 수 없습니다.");
                mapper.updateMethod(owner, id, method);
            }
        } catch (DuplicateKeyException duplicate) {
            throw new IllegalArgumentException("같은 이름의 결제수단이 이미 등록되어 있습니다.");
        }
    }

    @Transactional
    public void saveEntry(long owner, HouseholdEntryRequest entry) {
        writeEntry(owner, null, entry);
    }

    @Transactional
    public void updateEntry(long owner, long id, HouseholdEntryRequest entry) {
        var previous = mapper.selectEntryForUpdate(owner, id);
        if (previous == null) throw new IllegalArgumentException("수정할 내역을 찾을 수 없습니다.");
        writeEntry(owner, previous, entry);
    }

    @Transactional
    public boolean deleteEntry(long owner, long id) {
        return mapper.deleteEntry(owner, id) == 1;
    }

    private void writeEntry(long owner, HouseholdEntry previous, HouseholdEntryRequest entry) {
        if (entry == null || entry.methodId() == null || entry.type() == null || !TYPES.contains(entry.type())
                || entry.date() == null || entry.date().getYear() < 1000 || entry.date().isAfter(LocalDate.now(SEOUL))
                || entry.amount() == null || entry.amount() <= 0 || entry.amount() > 999999999999999L
                || entry.description() == null || entry.description().isBlank() || entry.description().strip().length() > 200
                || (entry.memo() != null && entry.memo().length() > 500)) {
            throw new IllegalArgumentException("날짜·금액·내역 제목을 확인해 주세요. 미래 날짜는 등록할 수 없습니다.");
        }
        var method = mapper.selectMethod(owner, entry.methodId());
        boolean sameMethod = previous != null && previous.methodId() == entry.methodId();
        if (method == null || (!sameMethod && !"Y".equals(method.activeYn()))) {
            throw new IllegalArgumentException("선택한 결제수단을 사용할 수 없습니다.");
        }

        boolean spend = "EXPENSE".equals(entry.type()) || "REFUND".equals(entry.type());
        String category = spend && entry.categoryCode() != null && !entry.categoryCode().isBlank() ? entry.categoryCode().strip() : null;
        if (category != null && (previous == null || !category.equals(previous.categoryCode())) && commonMapper.getCommonCodeList("CARD_EXP_CAT").stream().noneMatch(row -> category.equals(row.getCd()))) {
            throw new IllegalArgumentException("사용할 수 없는 카테고리입니다.");
        }
        String billMonth = null;
        if ("CARD_PAYMENT".equals(entry.type())) {
            boolean existingPayment = sameMethod && "CARD_PAYMENT".equals(previous.type())
                    && Objects.equals(previous.billMonth(), entry.billMonth());
            if ((!existingPayment && !method.hasBillingCycle()) || entry.billMonth() == null || !entry.billMonth().matches("[1-9][0-9]{3}(0[1-9]|1[0-2])")) {
                throw new IllegalArgumentException("납부 대상 카드와 청구월을 확인해 주세요.");
            }
            billMonth = entry.billMonth();
        } else if (spend && sameMethod && previous.date().equals(entry.date())
                && ("EXPENSE".equals(previous.type()) || "REFUND".equals(previous.type()))) {
            // 제목/금액 등만 수정할 때 이후 바뀐 카드 설정으로 과거 청구월을 덮지 않는다.
            billMonth = previous.billMonth();
        } else if (spend && method.hasBillingCycle()) {
            billMonth = calculateBillMonth(entry.date(), method.cutoffDay(), method.monthsBefore());
        }
        var validated = new HouseholdEntryRequest(entry.methodId(), entry.type(), entry.date(), entry.description().strip(),
                entry.amount(), null, category, spend && entry.business(), entry.memo());
        if (previous != null) {
            mapper.updateEntry(owner, previous.id(), validated, billMonth);
        } else if (mapper.insertEntry(owner, validated, billMonth) != 1) {
            throw new IllegalArgumentException("선택한 결제수단으로 저장할 수 없습니다.");
        }
    }

    static String calculateBillMonth(LocalDate date, int cutoffDay, int monthsBefore) {
        YearMonth month = YearMonth.from(date);
        if (date.getDayOfMonth() > Math.min(cutoffDay, month.lengthOfMonth())) month = month.plusMonths(1);
        return month.plusMonths(monthsBefore).format(BILL_MONTH);
    }

    private static boolean validDay(Integer value) {
        return value != null && value >= 1 && value <= 31;
    }
}
