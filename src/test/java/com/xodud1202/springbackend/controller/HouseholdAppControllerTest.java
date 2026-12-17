package com.xodud1202.springbackend.controller;
import org.junit.jupiter.api.Test;
import com.xodud1202.springbackend.mapper.CommonMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class HouseholdAppControllerTest {
 @Test void missingGoogleConfigurationFailsClosed() throws Exception {
   var db=mock(JdbcTemplate.class);
   var controller=new HouseholdAppController(db, mock(CommonMapper.class), "");
   var failure=assertThrows(ResponseStatusException.class,()->controller.login(new HouseholdAppController.Login("fake")));
   assertEquals(503,failure.getStatusCode().value());
   verifyNoInteractions(db);
 }
 @Test void absentOrMalformedTokenNeverQueriesDb() throws Exception {
   var db=mock(JdbcTemplate.class);
   var controller=new HouseholdAppController(db, mock(CommonMapper.class), "");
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
   db.execute("CREATE TABLE household.HOUSEHOLD_PAYMENT_METHOD (USER_ID BIGINT,PAYMENT_METHOD_ID BIGINT,METHOD_NAME VARCHAR(50),METHOD_TYPE VARCHAR(20),ISSUER_CD VARCHAR(30),CARD_LAST4 VARCHAR(4),ACTIVE_YN CHAR(1),DISP_ORD INT,DEFAULT_FUNDING_METHOD_ID BIGINT,SETTLEMENT_TYPE VARCHAR(10),PAYMENT_DAY INT,BILL_CUTOFF_DAY INT,CUTOFF_MONTHS_BEFORE INT)");
   db.execute("CREATE TABLE household.HOUSEHOLD_TXN (USER_ID BIGINT,TXN_ID BIGINT AUTO_INCREMENT,TXN_DATE DATE,DESCRIPTION VARCHAR(100),AMOUNT BIGINT,TXN_TYPE VARCHAR(20),CATEGORY_CD VARCHAR(30),PAYMENT_METHOD_ID BIGINT,CASH_DATE DATE,CASH_FLOW VARCHAR(10),DELETED_AT TIMESTAMP,SOURCE_TYPE VARCHAR(10),FROM_METHOD_ID BIGINT,TO_METHOD_ID BIGINT,BILL_MONTH VARCHAR(6),BILL_SOURCE VARCHAR(10),FUNDING_CLEARED_YN CHAR(1) DEFAULT 'N',MEMO VARCHAR(500),BUSINESS_YN CHAR(1) DEFAULT 'N')");
   db.execute("CREATE TABLE household.HOUSEHOLD_IMPORT (USER_ID BIGINT,IMPORT_ID BIGINT AUTO_INCREMENT PRIMARY KEY,EVENT_KEY VARCHAR(64),ISSUER_CD VARCHAR(30),CARD_LAST4 CHAR(4),PARTY_LABEL VARCHAR(100),AMOUNT BIGINT,EVENT_TYPE VARCHAR(20),EVENT_AT_UTC TIMESTAMP,REVIEW_STATUS VARCHAR(10) DEFAULT 'PENDING',TXN_ID BIGINT,SOURCE_APP VARCHAR(100),EVENT_DATE DATE,EVENT_DIRECTION VARCHAR(3),REVIEW_REASON VARCHAR(40),UNIQUE(USER_ID,SOURCE_APP,EVENT_KEY))");
   db.execute("CREATE TABLE household.HOUSEHOLD_IMPORT_RULE(USER_ID BIGINT,PAYMENT_METHOD_ID BIGINT,SOURCE_APP VARCHAR(100),ISSUER_CD VARCHAR(30),MASKED_SUFFIX VARCHAR(4),EVENT_DIRECTION VARCHAR(3),PARTY_HASH CHAR(64),TXN_TYPE VARCHAR(20),PRIMARY KEY(USER_ID,PAYMENT_METHOD_ID,SOURCE_APP,ISSUER_CD,MASKED_SUFFIX,EVENT_DIRECTION,PARTY_HASH))");
   var token="A".repeat(43);
   var hash=java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(token.getBytes(java.nio.charset.StandardCharsets.US_ASCII)));
   db.update("INSERT INTO household.HOUSEHOLD_APP_SESSION VALUES (1,?,'2099-12-31','2099-12-31')",hash);
   db.update("INSERT INTO household.HOUSEHOLD_PAYMENT_METHOD(USER_ID,PAYMENT_METHOD_ID,METHOD_NAME,METHOD_TYPE,ISSUER_CD,CARD_LAST4,ACTIVE_YN,DISP_ORD,DEFAULT_FUNDING_METHOD_ID,SETTLEMENT_TYPE) VALUES(1,11,'my card','CREDIT','KB_CARD','0123','Y',0,null,'BILLED'),(2,22,'other card','CREDIT','KB_CARD','0123','Y',0,null,'BILLED')");
   db.update("INSERT INTO household.HOUSEHOLD_TXN (USER_ID,TXN_ID,TXN_DATE,DESCRIPTION,AMOUNT,TXN_TYPE,CATEGORY_CD,PAYMENT_METHOD_ID,CASH_DATE,CASH_FLOW,DELETED_AT,SOURCE_TYPE) VALUES(1,101,'2026-12-11','mine',5000,'EXPENSE',null,11,null,'NONE',null,null),(2,202,'2026-12-11','other',5000,'EXPENSE',null,22,null,'NONE',null,null)");
   db.update("INSERT INTO household.HOUSEHOLD_IMPORT(USER_ID,IMPORT_ID,EVENT_KEY,ISSUER_CD,CARD_LAST4,PARTY_LABEL,AMOUNT,EVENT_TYPE,EVENT_AT_UTC,REVIEW_STATUS,TXN_ID) VALUES(2,302,REPEAT('1',64),'KB_CARD','0123','private',5000,'EXPENSE','2026-12-11','PENDING',null)");
   var catalog=mock(CommonMapper.class);
   var category = new com.xodud1202.springbackend.domain.common.CommonCodeVO();
   category.setCd("DINING");
   category.setCdNm("Dining");
   when(catalog.getCommonCodeList("CARD_EXP_CAT")).thenReturn(java.util.List.of(category));
   var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(new HouseholdAppController(db,catalog,"")).build();
   mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/household-app/month").queryParam("month","202612").header("Authorization","Bearer "+token))
      .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
      .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.categories.DINING").value("Dining"))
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
   db.update("INSERT INTO household.HOUSEHOLD_PAYMENT_METHOD(USER_ID,PAYMENT_METHOD_ID,METHOD_NAME,METHOD_TYPE,ISSUER_CD,CARD_LAST4,ACTIVE_YN,DISP_ORD,DEFAULT_FUNDING_METHOD_ID,SETTLEMENT_TYPE) VALUES(1,33,'Bank','BANK','KB_BANK',null,'Y',1,null,'IMMEDIATE')");
   db.update("INSERT INTO household.HOUSEHOLD_IMPORT(USER_ID,IMPORT_ID,EVENT_KEY,ISSUER_CD,CARD_LAST4,PARTY_LABEL,AMOUNT,EVENT_TYPE,EVENT_AT_UTC,REVIEW_STATUS,TXN_ID) VALUES(1,404,REPEAT('2',64),'KB_BANK',null,null,5000,'TRANSFER','2026-12-11','PENDING',null)");
   db.update("INSERT INTO household.HOUSEHOLD_PAYMENT_METHOD(USER_ID,PAYMENT_METHOD_ID,METHOD_NAME,METHOD_TYPE,ISSUER_CD,CARD_LAST4,ACTIVE_YN,DISP_ORD,DEFAULT_FUNDING_METHOD_ID,SETTLEMENT_TYPE) VALUES(1,34,'Second bank','BANK',null,null,'Y',2,null,'IMMEDIATE')");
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
   db.update("UPDATE household.HOUSEHOLD_PAYMENT_METHOD SET CARD_LAST4='007' WHERE PAYMENT_METHOD_ID=33");
   var importPath="/api/household-app/imports";
   String notice="{\"sourceApp\":\"com.kbstar.kbbank\",\"eventKey\":\""+ "a".repeat(64) +"\",\"issuerCode\":\"KB_BANK\",\"last4\":\"007\",\"title\":\"example employer\",\"amount\":9050,\"type\":\"TRANSFER\",\"date\":\"2026-12-13\",\"eventAtUtc\":\"2026-12-13T04:30:00Z\",\"eventDirection\":\"IN\"}";
   var result=mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(importPath).header("Authorization","Bearer "+token).contentType("application/json").content(notice))
     .andExpect(status.isOk()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.last4").value("007"))
     .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.eventDirection").value("IN"))
     .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.reason").value("CLASSIFICATION_REQUIRED")).andReturn();
   var id=new com.fasterxml.jackson.databind.ObjectMapper().readTree(result.getResponse().getContentAsString()).get("id").asText();
   mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(importPath+"/"+id+"/resolve").header("Authorization","Bearer "+token).contentType("application/json")
     .content("{\"methodId\":\"33\",\"reviewedType\":\"INCOME\",\"remember\":true}"))
     .andExpect(status.isOk()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.status").value("LINKED"));
   for(int i=0;i<2;i++)mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(importPath+"/"+id+"/resolve").header("Authorization","Bearer "+token).contentType("application/json")
     .content(i==0?"{\"methodId\":\"33\",\"reviewedType\":\"INCOME\"}":"{\"methodId\":\"34\",\"reviewedType\":\"EXPENSE\"}"))
     .andExpect(i==0?status.isOk():status.isConflict());
   assertEquals(33L,db.queryForObject("SELECT PAYMENT_METHOD_ID FROM household.HOUSEHOLD_TXN WHERE DESCRIPTION='example employer'",Long.class));
   String next=notice.replace("a".repeat(64),"b".repeat(64)).replace("2026-12-13","2026-12-14");
   for(int i=0;i<2;i++)mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(importPath).header("Authorization","Bearer "+token).contentType("application/json").content(next))
     .andExpect(status.isOk()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.status").value("LINKED"));
   assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM household.HOUSEHOLD_TXN WHERE TXN_DATE='2026-12-14' AND AMOUNT=9050 AND TXN_TYPE='INCOME'",Integer.class));
   db.update("INSERT INTO household.HOUSEHOLD_PAYMENT_METHOD(USER_ID,PAYMENT_METHOD_ID,METHOD_NAME,METHOD_TYPE,ISSUER_CD,CARD_LAST4,ACTIVE_YN,DISP_ORD,DEFAULT_FUNDING_METHOD_ID,SETTLEMENT_TYPE) VALUES(1,35,'Another bank','BANK','KB_BANK','007','Y',1,null,'IMMEDIATE')");
   mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(importPath).header("Authorization","Bearer "+token).contentType("application/json").content(next.replace("b".repeat(64),"c".repeat(64))))
     .andExpect(status.isOk()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.reason").value("METHOD_COLLISION"));

   String cardNotice="{\"sourceApp\":\"com.kbcard.cxh.appcard\",\"eventKey\":\""+ "d".repeat(64) +"\",\"issuerCode\":\"KB_CARD\",\"last4\":\"0123\",\"title\":\"sample merchant\",\"amount\":7130,\"type\":\"EXPENSE\",\"date\":\"2026-12-14\"}";
   mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(importPath).header("Authorization","Bearer "+token).contentType("application/json").content(cardNotice))
     .andExpect(status.isOk()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.status").value("LINKED"));
   var cardTxn=db.queryForObject("SELECT TXN_ID FROM household.HOUSEHOLD_TXN WHERE DESCRIPTION='sample merchant'",Long.class);
   mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/api/household-app/entries/"+cardTxn+"/title").header("Authorization","Bearer "+token).contentType("application/json").content("{\"title\":\"corrected merchant\"}"))
     .andExpect(status.isNoContent());
   mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(importPath).header("Authorization","Bearer "+token).contentType("application/json").content(cardNotice))
     .andExpect(status.isOk()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.status").value("LINKED"));
   assertEquals("corrected merchant",db.queryForObject("SELECT DESCRIPTION FROM household.HOUSEHOLD_TXN WHERE TXN_ID=?",String.class,cardTxn));
   db.update("INSERT INTO household.HOUSEHOLD_PAYMENT_METHOD(USER_ID,PAYMENT_METHOD_ID,METHOD_NAME,METHOD_TYPE,ACTIVE_YN,DISP_ORD,SETTLEMENT_TYPE) VALUES(1,36,'replacement card','CREDIT','Y',9,'BILLED')");
   var edit = "{\"date\":\"2026-12-14\",\"title\":\"edited alert\",\"amount\":7130,\"type\":\"EXPENSE\",\"methodId\":\"36\",\"category\":\"DINING\",\"memo\":\"receipt note\"}";
   mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/household-app/entries/"+cardTxn)
     .header("Authorization","Bearer "+token).contentType("application/json").content(edit))
     .andExpect(status.isOk())
     .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.methodId").value("36"))
     .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.category").value("DINING"))
     .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.memo").value("receipt note"))
     .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.amount").value(7130));
   assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM household.HOUSEHOLD_IMPORT WHERE TXN_ID=? AND REVIEW_STATUS='LINKED'",Integer.class,cardTxn));
   String refund=cardNotice.replace("d".repeat(64),"e".repeat(64)).replace("EXPENSE","REFUND");
   mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(importPath).header("Authorization","Bearer "+token).contentType("application/json").content(refund))
     .andExpect(status.isOk()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.reason").value("REFUND_REVIEW"));
   String newAlias=notice.replace("a".repeat(64),"f".repeat(64)).replace("007","008");
   var unbound=mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(importPath).header("Authorization","Bearer "+token).contentType("application/json").content(newAlias))
     .andExpect(status.isOk()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.reason").value("METHOD_UNLINKED")).andReturn();
   var unboundId=new com.fasterxml.jackson.databind.ObjectMapper().readTree(unbound.getResponse().getContentAsString()).get("id").asText();
   mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(importPath+"/"+unboundId+"/resolve").header("Authorization","Bearer "+token).contentType("application/json")
     .content("{\"methodId\":\"34\",\"reviewedType\":\"INCOME\",\"bindHint\":true}"))
     .andExpect(status.isOk()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.status").value("LINKED"));
   assertEquals("008",db.queryForObject("SELECT CARD_LAST4 FROM household.HOUSEHOLD_PAYMENT_METHOD WHERE PAYMENT_METHOD_ID=34",String.class));
   var body="{\"date\":\"2026-12-15\",\"title\":\"movement\",\"amount\":200,\"methodId\":\"33\",\"toMethodId\":\"34\",\"type\":\"TRANSFER\"}";
   var newTxn=mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/household-app/entries").header("Authorization","Bearer "+token).contentType("application/json").content(body))
     .andExpect(status.isCreated()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.cashFlow").value("INTERNAL"))
     .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.toMethodId").value("34")).andReturn();
   var txn=new com.fasterxml.jackson.databind.ObjectMapper().readTree(newTxn.getResponse().getContentAsString()).get("id").asText();
   assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM household.HOUSEHOLD_TXN WHERE TXN_ID=? AND FROM_METHOD_ID=33 AND TO_METHOD_ID=34",Integer.class,txn));
   mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/household-app/entries/"+txn).header("Authorization","Bearer "+token).contentType("application/json").content(body.replace("200","400")))
     .andExpect(status.isOk()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.amount").value(400));
   db.update("UPDATE household.HOUSEHOLD_TXN SET MEMO='keep existing memo',BUSINESS_YN='Y' WHERE TXN_ID=?",txn);
   mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/household-app/entries/"+txn).header("Authorization","Bearer "+token).contentType("application/json").content(body.replace("200","500")))
     .andExpect(status.isOk()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.memo").value("keep existing memo"))
     .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.business").value(true));
   mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/household-app/methods/11").header("Authorization","Bearer "+token).contentType("application/json")
     .content("{\"name\":\"Card alias updated\",\"paymentDay\":16,\"cutoffDay\":2,\"monthsBefore\":0,\"displayOrder\":3}"))
     .andExpect(status.isOk()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.last4").value("0123"))
     .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.cutoffDay").value(2));
   mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/household-app/entries/202").header("Authorization","Bearer "+token).contentType("application/json").content(body)).andExpect(status.isNotFound());
   mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/api/household-app/entries/"+txn).header("Authorization","Bearer "+token)).andExpect(status.isNoContent());
   mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/api/household-app/entries/202").header("Authorization","Bearer "+token)).andExpect(status.isNotFound());
   assertNotNull(db.queryForObject("SELECT DELETED_AT FROM household.HOUSEHOLD_TXN WHERE TXN_ID=?",java.time.LocalDateTime.class,txn));

 }
}
