package com.xodud1202.springbackend.mapper;

import com.xodud1202.springbackend.domain.work.household.HouseholdEntry;
import com.xodud1202.springbackend.domain.work.household.HouseholdMethod;
import com.xodud1202.springbackend.domain.work.household.HouseholdMethodRequest;
import com.xodud1202.springbackend.domain.work.household.HouseholdEntryRequest;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import java.time.LocalDate;
import java.util.List;

@Mapper
public interface HouseholdMapper {
    List<HouseholdMethod> selectMethods(@Param("owner") long owner);
    List<HouseholdEntry> selectEntries(@Param("owner") long owner, @Param("month") String month,
                                       @Param("start") LocalDate start, @Param("end") LocalDate end);
    HouseholdMethod selectMethod(@Param("owner") long owner, @Param("id") long id);
    int insertMethod(@Param("owner") long owner, @Param("method") HouseholdMethodRequest method);
    int updateMethod(@Param("owner") long owner, @Param("id") long id, @Param("method") HouseholdMethodRequest method);
    int deleteEntry(@Param("owner") long owner, @Param("id") long id);
    HouseholdEntry selectEntryForUpdate(@Param("owner") long owner, @Param("id") long id);
    int updateEntry(@Param("owner") long owner, @Param("id") long id, @Param("entry") HouseholdEntryRequest entry,
                    @Param("billMonth") String billMonth);
    int insertEntry(@Param("owner") long owner, @Param("entry") HouseholdEntryRequest entry,
                    @Param("billMonth") String billMonth);
}
