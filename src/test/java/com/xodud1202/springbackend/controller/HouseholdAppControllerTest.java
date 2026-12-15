package com.xodud1202.springbackend.controller;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class HouseholdAppControllerTest {
 @Test void missingGoogleConfigurationFailsClosed() throws Exception {
   var db=mock(JdbcTemplate.class);
   var controller=new HouseholdAppController(db, "");
   var failure=assertThrows(ResponseStatusException.class,()->controller.login(new HouseholdAppController.Login("fake")));
   assertEquals(503,failure.getStatusCode().value());
   verifyNoInteractions(db);
 }
 @Test void absentOrMalformedTokenNeverQueriesDb() throws Exception {
   var db=mock(JdbcTemplate.class);
   var controller=new HouseholdAppController(db, "");
   for(String authorization: new String[]{null,"Basic a","Bearer x","Bearer "}) {
     var failure=assertThrows(ResponseStatusException.class,()->controller.month(authorization,"202612"));
     assertEquals(401,failure.getStatusCode().value());
   }
   verifyNoInteractions(db);
 }
 @Test void monthAndResolveDoNotSeeAnotherAccountThroughMvc() throws Exception {
   var data=new org.springframework.jdbc.datasource.DriverManagerDataSource(
      "jdbc:h2:mem:householdApp;MODE=MySQL;DB_CLOSE_DELAY=-1","sa","");
   var db=new JdbcTemplate(data);
   db.execute("CREATE SCHEMA household");
   db.execute("CREATE ALIAS IF NOT EXISTS UTC_TIMESTAMP AS $$ java.time.LocalDateTime utc() { return java.time.LocalDateTime.now(java.time.ZoneOffset.UTC); } $$");
   db.execute("CREATE TABLE household.HOUSEHOLD_APP_SESSION (USER_ID BIGINT,ACCESS_HASH VARCHAR(64),ACCESS_EXPIRES TIMESTAMP,REFRESH_EXPIRES TIMESTAMP)");
   db.execute("CREATE TABLE household.HOUSEHOLD_PAYMENT_METHOD (USER_ID BIGINT,PAYMENT_METHOD_ID BIGINT,METHOD_NAME VARCHAR(50),METHOD_TYPE VARCHAR(20),ISSUER_CD VARCHAR(30),CARD_LAST4 VARCHAR(4),ACTIVE_YN CHAR(1),DISP_ORD INT,DEFAULT_FUNDING_METHOD_ID BIGINT,SETTLEMENT_TYPE VARCHAR(10))");
   db.execute("CREATE TABLE household.HOUSEHOLD_TXN (USER_ID BIGINT,TXN_ID BIGINT AUTO_INCREMENT,TXN_DATE DATE,DESCRIPTION VARCHAR(100),AMOUNT BIGINT,TXN_TYPE VARCHAR(20),CATEGORY_CD VARCHAR(30),PAYMENT_METHOD_ID BIGINT,CASH_DATE DATE,CASH_FLOW VARCHAR(10),DELETED_AT TIMESTAMP,SOURCE_TYPE VARCHAR(10),FROM_METHOD_ID BIGINT,TO_METHOD_ID BIGINT)");
   db.execute("CREATE TABLE household.HOUSEHOLD_IMPORT (USER_ID BIGINT,IMPORT_ID BIGINT,EVENT_KEY VARCHAR(64),ISSUER_CD VARCHAR(30),CARD_LAST4 CHAR(4),PARTY_LABEL VARCHAR(100),AMOUNT BIGINT,EVENT_TYPE VARCHAR(20),EVENT_AT_UTC TIMESTAMP,REVIEW_STATUS VARCHAR(10),TXN_ID BIGINT)");
   var token="A".repeat(43);
   var hash=java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(token.getBytes(java.nio.charset.StandardCharsets.US_ASCII)));
   db.update("INSERT INTO household.HOUSEHOLD_APP_SESSION VALUES (1,?,'2099-12-31','2099-12-31')",hash);
   db.update("INSERT INTO household.HOUSEHOLD_PAYMENT_METHOD VALUES(1,11,'my card','CREDIT','KB_CARD','0123','Y',0,null,'BILLED'),(2,22,'other card','CREDIT','KB_CARD','0123','Y',0,null,'BILLED')");
   db.update("INSERT INTO household.HOUSEHOLD_TXN (USER_ID,TXN_ID,TXN_DATE,DESCRIPTION,AMOUNT,TXN_TYPE,CATEGORY_CD,PAYMENT_METHOD_ID,CASH_DATE,CASH_FLOW,DELETED_AT,SOURCE_TYPE) VALUES(1,101,'2026-12-11','mine',5000,'EXPENSE',null,11,null,'NONE',null,null),(2,202,'2026-12-11','other',5000,'EXPENSE',null,22,null,'NONE',null,null)");
   db.update("INSERT INTO household.HOUSEHOLD_IMPORT VALUES(2,302,REPEAT('1',64),'KB_CARD','0123','private',5000,'EXPENSE','2026-12-11','PENDING',null)");
   var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(new HouseholdAppController(db,"")).build();
   mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/household-app/month").queryParam("month","202612").header("Authorization","Bearer "+token))
      .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
      .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.transactions.length()").value(1))
      .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.transactions[0].id").value("101"))
      .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.pending.length()").value(0));
   mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/household-app/imports/302/resolve")
      .header("Authorization","Bearer "+token).contentType("application/json").content("{\"methodId\":\"11\"}"))
      .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isNotFound());
   var status=org.springframework.test.web.servlet.result.MockMvcResultMatchers.status();
   for(String id:java.util.List.of("101","202")) {
     mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/api/household-app/entries/"+id+"/title")
       .header("Authorization","Bearer "+token).contentType("application/json").content("{\"title\":\"  New title  \"}"))
       .andExpect(id.equals("101")?status.isNoContent():status.isNotFound());
   }
   mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/api/household-app/entries/101/title")
       .header("Authorization","Bearer "+token).contentType("application/json").content("{\"title\":\"  \"}"))
       .andExpect(status.isBadRequest());
   assertEquals("New title",db.queryForObject("SELECT DESCRIPTION FROM household.HOUSEHOLD_TXN WHERE TXN_ID=101",String.class));
   assertEquals("other",db.queryForObject("SELECT DESCRIPTION FROM household.HOUSEHOLD_TXN WHERE TXN_ID=202",String.class));
   assertEquals(5000L,db.queryForObject("SELECT AMOUNT FROM household.HOUSEHOLD_TXN WHERE TXN_ID=101",Long.class));
   db.update("INSERT INTO household.HOUSEHOLD_PAYMENT_METHOD VALUES(1,33,'Bank','BANK','KB_BANK',null,'Y',1,null,'IMMEDIATE')");
   db.update("INSERT INTO household.HOUSEHOLD_IMPORT VALUES(1,404,REPEAT('2',64),'KB_BANK',null,null,5000,'TRANSFER','2026-12-11','PENDING',null)");
   db.update("INSERT INTO household.HOUSEHOLD_PAYMENT_METHOD VALUES(1,34,'Second bank','BANK',null,null,'Y',2,null,'IMMEDIATE')");
   var manualPath="/api/household-app/entries/transfers";
   for(String methodId:java.util.List.of("34","22")) {
     var body="{\"date\":\"2026-12-12\",\"title\":\"move\",\"amount\":1234,\"methodId\":\"33\",\"toMethodId\":\""+methodId+"\",\"type\":\"TRANSFER\"}";
     mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(manualPath)
        .header("Authorization","Bearer "+token).contentType("application/json").content(body))
        .andExpect(methodId.equals("34")?status.isCreated():status.isNotFound());
   }
   mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(manualPath)
      .header("Authorization","Bearer "+token).contentType("application/json")
      .content("{\"date\":\"2026-12-12\",\"title\":\"sent\",\"amount\":10000,\"methodId\":\"33\",\"type\":\"EXPENSE\"}"))
      .andExpect(status.isCreated());
   assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM household.HOUSEHOLD_TXN WHERE CASH_FLOW='INTERNAL' AND FROM_METHOD_ID=33 AND TO_METHOD_ID=34 AND AMOUNT=1234",Integer.class));
   assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM household.HOUSEHOLD_TXN WHERE TXN_TYPE='EXPENSE' AND CASH_FLOW='OUT' AND AMOUNT=10000 AND CASH_DATE='2026-12-12' AND PAYMENT_METHOD_ID=33",Integer.class));
   mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(manualPath)
      .header("Authorization","Bearer "+token).contentType("application/json")
      .content("{\"date\":\"2026-12-12\",\"title\":\"received\",\"amount\":12345,\"methodId\":\"34\",\"type\":\"INCOME\"}"))
      .andExpect(status.isCreated())
      .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.cashFlow").value("IN"));
   assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM household.HOUSEHOLD_TXN WHERE TXN_TYPE='INCOME' AND CASH_FLOW='IN' AND AMOUNT=12345 AND CASH_DATE='2026-12-12' AND PAYMENT_METHOD_ID=34",Integer.class));
   var reviewPath="/api/household-app/imports/404/resolve";
   mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(reviewPath)
      .header("Authorization","Bearer "+token).contentType("application/json").content("{\"methodId\":\"33\"}"))
      .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isUnprocessableEntity());
   assertEquals("PENDING",db.queryForObject("SELECT REVIEW_STATUS FROM household.HOUSEHOLD_IMPORT WHERE IMPORT_ID=404",String.class));
   mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(reviewPath)
      .header("Authorization","Bearer "+token).contentType("application/json").content("{\"methodId\":\"33\",\"reviewedType\":\"EXPENSE\"}"))
      .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
      .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.status").value("LINKED"));
   assertEquals("TRANSFER",db.queryForObject("SELECT EVENT_TYPE FROM household.HOUSEHOLD_IMPORT WHERE IMPORT_ID=404",String.class));
   assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM household.HOUSEHOLD_TXN WHERE DESCRIPTION=? AND CASH_FLOW='OUT' AND CASH_DATE='2026-12-11' AND TXN_TYPE='EXPENSE'",Integer.class,"\uC740\uD589 \uCD9C\uAE08"));
   mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(reviewPath)
      .header("Authorization","Bearer "+token).contentType("application/json").content("{\"reviewedType\":\"IGNORE\"}"))
      .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isConflict());
 }
}
