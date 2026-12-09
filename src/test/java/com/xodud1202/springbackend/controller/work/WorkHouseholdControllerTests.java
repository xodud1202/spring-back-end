package com.xodud1202.springbackend.controller.work;

import com.xodud1202.springbackend.common.exception.GlobalRestExceptionHandler;
import com.xodud1202.springbackend.common.work.WorkSessionPolicy;
import com.xodud1202.springbackend.domain.work.household.HouseholdMonth;
import com.xodud1202.springbackend.service.HouseholdService;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.YearMonth;
import java.util.List;
import java.util.Map;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import org.springframework.http.MediaType;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class WorkHouseholdControllerTests {
    @Test
    void deniesAnonymousAndUsesSessionOwnerAndStrictMonth() throws Exception {
        var service = mock(HouseholdService.class);
        var mvc = MockMvcBuilders.standaloneSetup(new WorkHouseholdController(service))
            .setControllerAdvice(new GlobalRestExceptionHandler()).build();
        String path = "/api/work/household";
        mvc.perform(get(path).param("month", "202612")).andExpect(status().isUnauthorized());
        var session = new MockHttpSession();
        WorkSessionPolicy.applyAuthenticatedSession(session, 7L);
        mvc.perform(get(path).session(session).param("month", "202613")).andExpect(status().isBadRequest());
        verifyNoInteractions(service);
        when(service.getMonth(7L, YearMonth.of(2026, 12))).thenReturn(new HouseholdMonth("202612", List.of(), List.of(), Map.of()));
        mvc.perform(get(path).session(session).param("month", "202612").param("owner", "8"))
            .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.month").value("202612"));
        verify(service).getMonth(7L, YearMonth.of(2026, 12));
    }
    @Test
    void deletesOnlyForAuthenticatedSessionOwner() throws Exception {
        var service = mock(HouseholdService.class);
        var mvc = MockMvcBuilders.standaloneSetup(new WorkHouseholdController(service))
            .setControllerAdvice(new GlobalRestExceptionHandler()).build();
        String path = "/api/work/household/entries/19";
        mvc.perform(delete(path)).andExpect(status().isUnauthorized());
        verifyNoInteractions(service);

        var session = new MockHttpSession();
        WorkSessionPolicy.applyAuthenticatedSession(session, 7L);
        when(service.deleteEntry(7L, 19L)).thenReturn(true);
        mvc.perform(delete(path).session(session).param("owner", "8"))
            .andExpect(status().isNoContent()).andExpect(header().string("Cache-Control", "no-store"));
        mvc.perform(delete("/api/work/household/entries/20").session(session))
            .andExpect(status().isNotFound()).andExpect(header().string("Cache-Control", "no-store"));
        verify(service).deleteEntry(7L, 19L);
        verify(service).deleteEntry(7L, 20L);
        verifyNoMoreInteractions(service);
    }

    @Test
    void updatesOnlyForAuthenticatedSessionOwner() throws Exception {
        var service = mock(HouseholdService.class);
        var mvc = MockMvcBuilders.standaloneSetup(new WorkHouseholdController(service))
            .setControllerAdvice(new GlobalRestExceptionHandler()).build();
        String path = "/api/work/household/entries/19";
        String body = """
            {"methodId":1,"type":"EXPENSE","date":"2026-11-19","description":"수정","amount":12345,"memo":"메모"}
            """;
        mvc.perform(put(path).contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isUnauthorized());
        verifyNoInteractions(service);
        var session = new MockHttpSession();
        WorkSessionPolicy.applyAuthenticatedSession(session, 7L);
        mvc.perform(put(path).session(session).param("owner", "8").contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isNoContent()).andExpect(header().string("Cache-Control", "no-store"));
        verify(service).updateEntry(eq(7L), eq(19L), argThat(entry -> entry.amount() == 12345L && "메모".equals(entry.memo())));
    }
}
