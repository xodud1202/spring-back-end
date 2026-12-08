package com.xodud1202.springbackend.mapper;

import com.xodud1202.springbackend.domain.work.household.HouseholdEntry;
import com.xodud1202.springbackend.domain.work.household.HouseholdMethod;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import java.time.LocalDate;
import java.util.List;

@Mapper
public interface HouseholdMapper {
    List<HouseholdMethod> selectMethods(@Param("owner") long owner);
    List<HouseholdEntry> selectEntries(@Param("owner") long owner, @Param("month") String month,
                                       @Param("start") LocalDate start, @Param("end") LocalDate end);
}
