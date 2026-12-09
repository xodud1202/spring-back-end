package com.xodud1202.springbackend.mapper;

import com.xodud1202.springbackend.domain.work.household.HouseholdEntry;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.*;

class HouseholdMapperTests {
    @Test
    void separatesOwnersAndFetchesBillingAndUsageAcrossMonthBoundaries() throws Exception {
        var source = new JdbcDataSource();
        source.setURL("jdbc:h2:mem:household;MODE=MySQL;DB_CLOSE_DELAY=-1");
        try (var connection = source.getConnection(); var sql = connection.createStatement()) {
            sql.execute("CREATE TABLE HOUSEHOLD_PAYMENT_METHOD (PAYMENT_METHOD_ID BIGINT, USER_ID BIGINT, METHOD_NAME VARCHAR(100), METHOD_TYPE VARCHAR(16), PAYMENT_DAY INT, DISP_ORD INT DEFAULT 0, BILL_CUTOFF_DAY INT, CUTOFF_MONTHS_BEFORE INT, ACTIVE_YN CHAR(1) DEFAULT 'Y')");
            sql.execute("CREATE TABLE HOUSEHOLD_TXN (TXN_ID BIGINT AUTO_INCREMENT, PAYMENT_METHOD_ID BIGINT, TXN_TYPE VARCHAR(16), TXN_DATE DATE, DESCRIPTION VARCHAR(200), AMOUNT DECIMAL(15,0), BILL_MONTH CHAR(6), CATEGORY_CD VARCHAR(30), BUSINESS_YN CHAR(1), MEMO VARCHAR(500), PRIMARY KEY (TXN_ID))");
            sql.execute("INSERT INTO HOUSEHOLD_PAYMENT_METHOD (PAYMENT_METHOD_ID, USER_ID, METHOD_NAME, METHOD_TYPE, PAYMENT_DAY, DISP_ORD) VALUES (1, 7, '카드', 'CREDIT', 16, 0), (2, 7, '현금', 'CASH', NULL, 1), (3, 8, '다른 카드', 'CREDIT', 16, 0)");
            sql.execute("""
                INSERT INTO HOUSEHOLD_TXN (TXN_ID, PAYMENT_METHOD_ID, TXN_TYPE, TXN_DATE, DESCRIPTION, AMOUNT, BILL_MONTH, CATEGORY_CD, BUSINESS_YN) VALUES
                (1, 1, 'EXPENSE', '2026-11-19', '구매', 30000, '202612', NULL, 'N'),
                (2, 1, 'CARD_PAYMENT', '2027-01-02', '12월 결제', 30000, '202612', NULL, 'N'),
                (3, 2, 'EXPENSE', '2026-12-01', '현금', 2500, NULL, NULL, 'Y'),
                (4, 3, 'EXPENSE', '2026-12-01', '타인', 4000, '202612', NULL, 'N'),
                (5, 2, 'EXPENSE', '2027-01-01', '다음 달', 1000, NULL, NULL, 'N')
                """);
        }
        var config = new Configuration(new Environment("test", new JdbcTransactionFactory(), source));
        String path = "mapper/HouseholdMapper.xml";
        try (var stream = getClass().getClassLoader().getResourceAsStream(path)) {
            new XMLMapperBuilder(stream, config, path, config.getSqlFragments()).parse();
        }
        try (var session = new SqlSessionFactoryBuilder().build(config).openSession()) {
            var mapper = session.getMapper(HouseholdMapper.class);
            var methods = mapper.selectMethods(7L);
            assertEquals(2, methods.size());
            assertNull(methods.get(1).paymentDay());
            assertEquals("카드", methods.getFirst().name());
            assertEquals(0, methods.getFirst().displayOrder());
            var reordered = new com.xodud1202.springbackend.domain.work.household.HouseholdMethodRequest("카드", "CREDIT", 16, 2, 0, 10);
            assertEquals(1, mapper.updateMethod(7L, 1, reordered));
            assertEquals(java.util.List.of(1, 10), mapper.selectMethods(7L).stream().map(row -> row.displayOrder()).toList());
            var start = LocalDate.of(2026, 12, 1);
            var dec = mapper.selectEntries(7L, "202612", start, start.plusMonths(1));
            assertEquals(java.util.List.of(2L, 3L, 1L), dec.stream().map(HouseholdEntry::id).toList());
            assertEquals(30000, dec.getLast().amount());
            assertEquals(LocalDate.of(2026, 11, 19), dec.getLast().date());
            assertEquals(1, mapper.selectEntries(8L, "202612", start, start.plusMonths(1)).size());
            var jan = mapper.selectEntries(7L, "202701", start.plusMonths(1), start.plusMonths(2));
            assertEquals(java.util.List.of(2L, 5L, 1L), jan.stream().map(HouseholdEntry::id).toList());
            var prior = mapper.selectEntryForUpdate(7L, 1L);
            assertEquals("202612", prior.billMonth());
            assertNull(mapper.selectEntryForUpdate(8L, 1L));
            var revised = new com.xodud1202.springbackend.domain.work.household.HouseholdEntryRequest(1L, "EXPENSE",
                prior.date(), "수정 검증", 12345L, null, null, true, "수정 메모");
            assertEquals(0, mapper.updateEntry(8L, 1L, revised, prior.billMonth()));
            assertEquals(0, mapper.updateEntry(7L, 4L, revised, prior.billMonth()));
            assertEquals(1, mapper.updateEntry(7L, 1L, revised, prior.billMonth()));
            var updated = mapper.selectEntryForUpdate(7L, 1L);
            assertEquals("수정 메모", updated.memo());
            assertEquals(12345, updated.amount());
            assertEquals("202612", updated.billMonth());
            var nov = start.minusMonths(1);
            assertEquals(java.util.List.of(1L), mapper.selectEntries(7L, "202611", nov, start)
                .stream().map(HouseholdEntry::id).toList());
            var purchase = new com.xodud1202.springbackend.domain.work.household.HouseholdEntryRequest(2L, "EXPENSE",
                start.plusDays(6), "등록 검증", 3500L, null, null, true, "메모");
            assertEquals(0, mapper.insertEntry(8L, purchase, null));
            assertEquals(1, mapper.insertEntry(7L, purchase, null));
            assertTrue(mapper.selectEntries(7L, "202612", start, start.plusMonths(1)).stream()

                .anyMatch(row -> row.description().equals("등록 검증") && row.billMonth() == null && row.businessYn().equals("Y")));

            assertEquals(0, mapper.deleteEntry(8L, 1L));
            assertEquals(0, mapper.deleteEntry(7L, 4L));
            assertEquals(1, mapper.deleteEntry(7L, 1L));
            assertEquals(0, mapper.deleteEntry(7L, 1L));
            assertTrue(mapper.selectEntries(7L, "202611", nov, start).isEmpty());
            assertEquals(java.util.List.of(2L, 5L), mapper.selectEntries(7L, "202701", start.plusMonths(1), start.plusMonths(2))
                .stream().map(HouseholdEntry::id).toList());
            assertEquals(java.util.List.of(4L), mapper.selectEntries(8L, "202612", start, start.plusMonths(1))
                .stream().map(HouseholdEntry::id).toList());
        }
    }
}
