package com.xodud1202.springbackend.service;

import com.xodud1202.springbackend.domain.work.household.*;
import com.xodud1202.springbackend.mapper.CommonMapper;
import com.xodud1202.springbackend.mapper.HouseholdMapper;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class HouseholdServiceTests {
    @Test
    void computesCutoffAndRollover() {
        assertEquals("202612", HouseholdService.calculateBillMonth(LocalDate.of(2026, 12, 2), 2, 0));
        assertEquals("202701", HouseholdService.calculateBillMonth(LocalDate.of(2026, 12, 3), 2, 0));
        assertEquals("202803", HouseholdService.calculateBillMonth(LocalDate.of(2028, 2, 29), 31, 1));
    }

    @Test
    void newTransactionsUseServerRulesAndRequireOwnerMethod() {
        var mapper = mock(HouseholdMapper.class);
        var service = new HouseholdService(mapper, mock(CommonMapper.class));
        var date = LocalDate.of(2024, 12, 3);
        var entry = new HouseholdEntryRequest(9L, "EXPENSE", date, "테스트", 25000L, "202412", null, true, "메모");
        when(mapper.selectMethod(7L, 9L)).thenReturn(new HouseholdMethod(9L, "카드", "CREDIT", 16, 2, 0, "Y", 10));
        when(mapper.insertEntry(eq(7L), any(), eq("202501"))).thenReturn(1);
        service.saveEntry(7, entry);
        verify(mapper).insertEntry(eq(7L), argThat(r -> r.billMonth() == null && r.business()), eq("202501"));
        assertThrows(IllegalArgumentException.class, () -> service.saveEntry(8, entry));
        verify(mapper, never()).insertEntry(eq(8L), any(), any());
        var payment = new HouseholdEntryRequest(9L, "CARD_PAYMENT", date, "카드 대금", 25000L, "202411", null, false, null);
        when(mapper.insertEntry(eq(7L), any(), eq("202411"))).thenReturn(1);
        service.saveEntry(7, payment);
        verify(mapper).insertEntry(eq(7L), argThat(r -> r.type().equals("CARD_PAYMENT")), eq("202411"));
    }

    @Test
    void acceptsImmediatePaymentMethodAndRejectsPartialBillingRule() {
        var mapper = mock(HouseholdMapper.class);
        var service = new HouseholdService(mapper, mock(CommonMapper.class));
        var debit = new HouseholdMethodRequest("체크카드", "CHECK", null, null, null, 2);
        service.saveMethod(7, null, debit);
        verify(mapper).insertMethod(7, debit);
        assertThrows(IllegalArgumentException.class, () -> service.saveMethod(7, null,
            new HouseholdMethodRequest("카드", "CREDIT", 16, null, 0, 1)));
        assertThrows(IllegalArgumentException.class, () -> service.saveMethod(8, 9L, debit));
    }
}
