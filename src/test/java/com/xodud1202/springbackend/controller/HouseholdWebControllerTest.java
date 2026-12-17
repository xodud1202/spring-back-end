package com.xodud1202.springbackend.controller;

import com.xodud1202.springbackend.mapper.CommonMapper;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class HouseholdWebControllerTest {
    @Test void webUsesMobileOwnerAndDataButNotOtherOwners() throws Exception {
        var db=new JdbcTemplate(new DriverManagerDataSource(
            "jdbc:h2:mem:householdWeb;MODE=MySQL;DB_CLOSE_DELAY=-1","sa",""));
        db.execute("CREATE SCHEMA household");
        db.execute("CREATE ALIAS IF NOT EXISTS UTC_TIMESTAMP AS $$ java.time.LocalDateTime utc() {return java.time.LocalDateTime.now(java.time.ZoneOffset.UTC);} $$");
        db.execute("CREATE TABLE household.HOUSEHOLD_APP_SESSION (USER_ID BIGINT,ACCESS_HASH VARCHAR(64),ACCESS_EXPIRES TIMESTAMP,REFRESH_EXPIRES TIMESTAMP)");
        db.execute("""
          CREATE TABLE household.HOUSEHOLD_PAYMENT_METHOD (USER_ID BIGINT,PAYMENT_METHOD_ID BIGINT AUTO_INCREMENT PRIMARY KEY,
            METHOD_NAME VARCHAR(100),METHOD_TYPE VARCHAR(20),SETTLEMENT_TYPE VARCHAR(10),PAYMENT_DAY INT,BILL_CUTOFF_DAY INT,
            CUTOFF_MONTHS_BEFORE INT,ISSUER_CD VARCHAR(30),CARD_LAST4 VARCHAR(4),ACTIVE_YN CHAR(1) DEFAULT 'Y',DISP_ORD INT,DEFAULT_FUNDING_METHOD_ID BIGINT)
          """);
        db.execute("""
          CREATE TABLE household.HOUSEHOLD_TXN (USER_ID BIGINT,TXN_ID BIGINT AUTO_INCREMENT PRIMARY KEY,TXN_DATE DATE,
            DESCRIPTION VARCHAR(200),AMOUNT BIGINT,TXN_TYPE VARCHAR(20),CATEGORY_CD VARCHAR(30),PAYMENT_METHOD_ID BIGINT,
            CASH_DATE DATE,CASH_FLOW VARCHAR(10),DELETED_AT TIMESTAMP,SOURCE_TYPE VARCHAR(10),BILL_MONTH CHAR(6),
            BILL_SOURCE VARCHAR(10),BUSINESS_YN CHAR(1),MEMO VARCHAR(500),FROM_METHOD_ID BIGINT,FUNDING_CLEARED_YN CHAR(1) DEFAULT 'N',TO_METHOD_ID BIGINT)
          """);
        db.execute("""
          CREATE TABLE household.HOUSEHOLD_IMPORT (USER_ID BIGINT,IMPORT_ID BIGINT,EVENT_KEY VARCHAR(64),ISSUER_CD VARCHAR(30),
          CARD_LAST4 CHAR(4),PARTY_LABEL VARCHAR(100),AMOUNT BIGINT,EVENT_TYPE VARCHAR(20),EVENT_AT_UTC TIMESTAMP,REVIEW_STATUS VARCHAR(10),TXN_ID BIGINT,SOURCE_APP VARCHAR(100),EVENT_DATE DATE,EVENT_DIRECTION VARCHAR(3),REVIEW_REASON VARCHAR(40))
          """);
        db.execute("CREATE TABLE household.HOUSEHOLD_IMPORT_RULE(USER_ID BIGINT,PAYMENT_METHOD_ID BIGINT)");
        var raw="A".repeat(43);
        var hash=java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
            .digest(raw.getBytes(java.nio.charset.StandardCharsets.US_ASCII)));
        db.update("INSERT INTO household.HOUSEHOLD_APP_SESSION VALUES (1,?,'2099-12-31','2099-12-31')",hash);
        db.update("""
          INSERT INTO household.HOUSEHOLD_PAYMENT_METHOD(USER_ID,PAYMENT_METHOD_ID,METHOD_NAME,METHOD_TYPE,
              SETTLEMENT_TYPE,PAYMENT_DAY,BILL_CUTOFF_DAY,CUTOFF_MONTHS_BEFORE,DISP_ORD,ISSUER_CD,CARD_LAST4)
          VALUES (1,11,'my card','CREDIT','BILLED',16,2,0,1,'KB_CARD','0123'),(2,22,'other','BANK','IMMEDIATE',NULL,NULL,NULL,1,NULL,NULL)
          """);
        var today=LocalDate.now(ZoneId.of("Asia/Seoul"));
        var date=today.minusDays(1); var month=date.format(DateTimeFormatter.ofPattern("uuuuMM"));
        db.update("""
          INSERT INTO household.HOUSEHOLD_TXN(USER_ID,TXN_ID,TXN_DATE,CASH_DATE,DESCRIPTION,AMOUNT,TXN_TYPE,
          PAYMENT_METHOD_ID,CASH_FLOW,SOURCE_TYPE,BILL_MONTH,BILL_SOURCE)
          VALUES (2,202,?,?,'stranger',9999,'EXPENSE',22,'OUT','MANUAL',NULL,NULL),
                 (1,201,?,?,'old imported',3210,'EXPENSE',11,'OUT','MOBILE',NULL,NULL)
          """,date,date,date,date);
        var auth=new HouseholdAppController(db,mock(CommonMapper.class),"");
        var web=new HouseholdWebController(auth,db,mock(CommonMapper.class));
        var mvc=MockMvcBuilders.standaloneSetup(auth,web).setControllerAdvice(new HouseholdStatusAdvice(), new com.xodud1202.springbackend.common.exception.GlobalRestExceptionHandler()).build();
        var path="/api/household-app/web";
        var bearer="Bearer "+raw;
        mvc.perform(get(path).queryParam("month",month)).andExpect(status().isUnauthorized());
        mvc.perform(get(path).queryParam("month",month).header("Authorization",bearer))
            .andExpect(status().isOk()).andExpect(jsonPath("$.methods.length()").value(1))
            .andExpect(jsonPath("$.entries.length()").value(1)).andExpect(jsonPath("$.entries[0].id").value(201));
        var payload="{\"methodId\":11,\"type\":\"EXPENSE\",\"date\":\""+date+
            "\",\"description\":\"web change\",\"amount\":4567,\"business\":true}";
        mvc.perform(put(path+"/entries/202").header("Authorization",bearer).contentType("application/json").content(payload))
            .andExpect(status().isNotFound());
        mvc.perform(delete(path+"/entries/202").header("Authorization",bearer)).andExpect(status().isNotFound());
        mvc.perform(put(path+"/entries/201").header("Authorization",bearer).contentType("application/json").content(payload))
            .andExpect(status().isNoContent());
        assertEquals(date,db.queryForObject("SELECT CASH_DATE FROM household.HOUSEHOLD_TXN WHERE TXN_ID=201",LocalDate.class));
        mvc.perform(get("/api/household-app/month").queryParam("month",month).header("Authorization",bearer))
            .andExpect(status().isOk()).andExpect(jsonPath("$.transactions[0].title").value("web change"));
        mvc.perform(post(path+"/entries").header("Authorization",bearer).contentType("application/json").content(payload.replace("methodId\":11","methodId\":22")))
            .andExpect(status().isNotFound());
        mvc.perform(post(path+"/entries").header("Authorization",bearer).contentType("application/json").content(payload))
            .andExpect(status().isCreated());
        mvc.perform(put(path+"/methods/11").header("Authorization",bearer).contentType("application/json")
            .content("{\"name\":\"updated\",\"type\":\"CREDIT\",\"paymentDay\":16,\"cutoffDay\":2,\"monthsBefore\":0,\"displayOrder\":2}"))
            .andExpect(status().isNoContent());
        assertEquals("0123",db.queryForObject("SELECT CARD_LAST4 FROM household.HOUSEHOLD_PAYMENT_METHOD WHERE PAYMENT_METHOD_ID=11",String.class));
        mvc.perform(delete(path+"/entries/201").header("Authorization",bearer)).andExpect(status().isNoContent());
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM household.HOUSEHOLD_TXN WHERE TXN_ID=201 AND DELETED_AT IS NOT NULL",Integer.class));
        db.update("INSERT INTO household.HOUSEHOLD_PAYMENT_METHOD(USER_ID,PAYMENT_METHOD_ID,METHOD_NAME,METHOD_TYPE) VALUES(1,12,'bank','BANK')");
        db.update("""
          INSERT INTO household.HOUSEHOLD_TXN(USER_ID,TXN_ID,TXN_DATE,CASH_DATE,DESCRIPTION,AMOUNT,TXN_TYPE,PAYMENT_METHOD_ID,CASH_FLOW)
          VALUES(1,901,?,?,'card bill',4000,'CARD_PAYMENT',11,'OUT')
          """,date,date);
        mvc.perform(put("/api/household-app/entries/901/funding").header("Authorization",bearer)
          .contentType("application/json").content("{\"fromMethodId\":\"22\"}")).andExpect(status().isNotFound());
        mvc.perform(put("/api/household-app/entries/901/funding").header("Authorization",bearer)
          .contentType("application/json").content("{\"fromMethodId\":\"12\"}")).andExpect(status().isNoContent());
        assertEquals(12L,db.queryForObject("SELECT FROM_METHOD_ID FROM household.HOUSEHOLD_TXN WHERE TXN_ID=901",Long.class));
        assertEquals(11L,db.queryForObject("SELECT PAYMENT_METHOD_ID FROM household.HOUSEHOLD_TXN WHERE TXN_ID=901",Long.class));
        assertEquals(4000L,db.queryForObject("SELECT AMOUNT FROM household.HOUSEHOLD_TXN WHERE TXN_ID=901",Long.class));
        mvc.perform(get("/api/household-app/month").queryParam("month",month).header("Authorization",bearer))
          .andExpect(status().isOk()).andExpect(jsonPath("$.transactions[0].fromMethod").value("bank"));
        db.update("""
          INSERT INTO household.HOUSEHOLD_TXN(USER_ID,TXN_ID,TXN_DATE,CASH_DATE,DESCRIPTION,AMOUNT,TXN_TYPE,PAYMENT_METHOD_ID,CASH_FLOW,FUNDING_CLEARED_YN)
          VALUES (1,902,?,?,'untouched',1500,'CARD_PAYMENT',11,'OUT','N'),(1,903,?,?,'cleared',2000,'CARD_PAYMENT',11,'OUT','Y')
          """,date,date,date,date);
        mvc.perform(patch(path+"/methods/11/default-funding").header("Authorization",bearer)
          .contentType("application/json").content("{\"fundingMethodId\":\"22\"}")).andExpect(status().isNotFound());
        mvc.perform(patch(path+"/methods/11/default-funding").header("Authorization",bearer)
          .contentType("application/json").content("{\"fundingMethodId\":\"12\",\"applyToExisting\":true}"))
          .andExpect(status().isOk()).andExpect(jsonPath("$.updatedCount").value(1)).andExpect(jsonPath("$.method.defaultFundingMethodId").value(12));
        assertEquals(12L,db.queryForObject("SELECT FROM_METHOD_ID FROM household.HOUSEHOLD_TXN WHERE TXN_ID=902",Long.class));
        assertNull(db.queryForObject("SELECT FROM_METHOD_ID FROM household.HOUSEHOLD_TXN WHERE TXN_ID=903",Long.class));
        db.update("INSERT INTO household.HOUSEHOLD_PAYMENT_METHOD(USER_ID,PAYMENT_METHOD_ID,METHOD_NAME,METHOD_TYPE,SETTLEMENT_TYPE) VALUES(1,13,'check','CHECK','IMMEDIATE')");
        mvc.perform(patch("/api/household-app/methods/13/default-funding").header("Authorization",bearer)
          .contentType("application/json").content("{\"fundingMethodId\":\"12\"}"))
          .andExpect(status().isOk()).andExpect(jsonPath("$.method.defaultFundingMethodId").value("12"));
        var payment="{\"methodId\":11,\"type\":\"CARD_PAYMENT\",\"date\":\""+date+"\",\"description\":\"new card bill\",\"billMonth\":\""+month+"\",\"amount\":3000}";
        mvc.perform(post(path+"/entries").header("Authorization",bearer).contentType("application/json").content(payment))
          .andExpect(status().isCreated());
        assertEquals(12L,db.queryForObject("SELECT FROM_METHOD_ID FROM household.HOUSEHOLD_TXN WHERE DESCRIPTION='new card bill'",Long.class));
        var checkPayload="{\"methodId\":13,\"type\":\"EXPENSE\",\"date\":\""+date+"\",\"description\":\"check debit\",\"amount\":123}";
        mvc.perform(post(path+"/entries").header("Authorization",bearer).contentType("application/json").content(checkPayload))
          .andExpect(status().isCreated());
        assertEquals(12L,db.queryForObject("SELECT FROM_METHOD_ID FROM household.HOUSEHOLD_TXN WHERE DESCRIPTION='check debit'",Long.class));
        assertEquals(13L,db.queryForObject("SELECT PAYMENT_METHOD_ID FROM household.HOUSEHOLD_TXN WHERE DESCRIPTION='check debit'",Long.class));
        var checkId=db.queryForObject("SELECT TXN_ID FROM household.HOUSEHOLD_TXN WHERE DESCRIPTION='check debit'",Long.class);
        mvc.perform(put(path+"/entries/"+checkId).header("Authorization",bearer).contentType("application/json")
          .content(checkPayload.substring(0,checkPayload.length()-1)+",\"useDefaultFunding\":false}"))
          .andExpect(status().isNoContent());
        assertNull(db.queryForObject("SELECT FROM_METHOD_ID FROM household.HOUSEHOLD_TXN WHERE TXN_ID=?",Long.class,checkId));
        mvc.perform(patch(path+"/methods/13/default-funding").header("Authorization",bearer)
          .contentType("application/json").content("{\"fundingMethodId\":\"12\",\"applyToExisting\":true}"))
          .andExpect(status().isOk()).andExpect(jsonPath("$.updatedCount").value(0));
        assertEquals("Y",db.queryForObject("SELECT FUNDING_CLEARED_YN FROM household.HOUSEHOLD_TXN WHERE TXN_ID=?",String.class,checkId));
        db.update("INSERT INTO household.HOUSEHOLD_PAYMENT_METHOD(USER_ID,PAYMENT_METHOD_ID,METHOD_NAME,METHOD_TYPE,SETTLEMENT_TYPE) VALUES(1,14,'wallet','WALLET','IMMEDIATE')");
        var transfer="{\"methodId\":12,\"toMethodId\":14,\"type\":\"TRANSFER\",\"date\":\""+date+"\",\"description\":\"cash movement\",\"amount\":3200}";
        mvc.perform(post(path+"/entries").header("Authorization",bearer).contentType("application/json").content(transfer))
          .andExpect(status().isCreated());
        var transferId=db.queryForObject("SELECT TXN_ID FROM household.HOUSEHOLD_TXN WHERE DESCRIPTION='cash movement'",Long.class);
        mvc.perform(get(path).queryParam("month",month).header("Authorization",bearer))
          .andExpect(status().isOk()).andExpect(jsonPath("$.entries[0].toMethodId").value(14))
          .andExpect(jsonPath("$.entries[0].cashFlow").value("INTERNAL")).andExpect(jsonPath("$.pending").isArray());
        mvc.perform(put(path+"/entries/"+transferId).header("Authorization",bearer).contentType("application/json").content(transfer.replace("3200","3300")))
          .andExpect(status().isNoContent());
        assertEquals(3300L,db.queryForObject("SELECT AMOUNT FROM household.HOUSEHOLD_TXN WHERE TXN_ID=?",Long.class,transferId));
        mvc.perform(delete(path+"/entries/"+transferId).header("Authorization",bearer)).andExpect(status().isNoContent());
        mvc.perform(put(path+"/methods/12").header("Authorization",bearer).contentType("application/json")
          .content("{\"name\":\"main bank\",\"type\":\"BANK\",\"issuerCode\":\"KB_BANK\",\"last4\":\"007\"}")).andExpect(status().isNoContent());
        assertEquals("007",db.queryForObject("SELECT CARD_LAST4 FROM household.HOUSEHOLD_PAYMENT_METHOD WHERE PAYMENT_METHOD_ID=12",String.class));
        mvc.perform(post(path+"/methods").header("Authorization",bearer).contentType("application/json")
          .content("{\"name\":\"card without cycle\",\"type\":\"CREDIT\",\"issuerCode\":\"KB_CARD\",\"last4\":\"9001\"}")).andExpect(status().isCreated());
        var noCycle=db.queryForObject("SELECT PAYMENT_METHOD_ID FROM household.HOUSEHOLD_PAYMENT_METHOD WHERE METHOD_NAME='card without cycle'",Long.class);
        mvc.perform(post(path+"/entries").header("Authorization",bearer).contentType("application/json")
          .content(payload.replace("methodId\":11","methodId\":"+noCycle).replace("web change","no cycle purchase")))
          .andExpect(status().isCreated());
        assertEquals("NONE",db.queryForObject("SELECT CASH_FLOW FROM household.HOUSEHOLD_TXN WHERE DESCRIPTION='no cycle purchase'",String.class));

    }
}
