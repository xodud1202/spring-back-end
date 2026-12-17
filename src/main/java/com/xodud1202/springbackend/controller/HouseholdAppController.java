package com.xodud1202.springbackend.controller;

import com.google.api.client.googleapis.auth.oauth2.GoogleIdTokenVerifier;
import com.google.api.client.googleapis.javanet.GoogleNetHttpTransport;
import com.google.api.client.json.gson.GsonFactory;
import com.xodud1202.springbackend.mapper.CommonMapper;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.security.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.core.annotation.Order;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

@RestController
@RequestMapping("/api/household-app")
@ConditionalOnProperty(name="household.app.enabled", havingValue="true")
public class HouseholdAppController {
    public record User(String id, String name, String email) {}
    public record Login(String idToken) {}
    public record Refresh(String refreshToken) {}
    public record Session(String accessToken, String refreshToken, User user) {}
    public record Method(String id, String name, String type, String issuerCode, String last4, String defaultFundingMethodId, @com.fasterxml.jackson.annotation.JsonIgnore String settlementType,
                         Integer paymentDay, Integer cutoffDay, Integer monthsBefore, Integer displayOrder) {}
    public record Entry(String id, String date, String title, long amount, String type, String category,
                        String method, String cashDate, String cashFlow, String methodId, String fromMethodId, String fromMethod,
                        String toMethodId, String toMethod, String sourceType, String memo, boolean business, String billMonth) {}
    public record Funding(String fromMethodId) {}
    public record DefaultFunding(String fundingMethodId, Boolean applyToExisting) {}
    public record DefaultFundingResult(Method method, int updatedCount) {}
    public record Import(String id, String eventKey, String issuerCode, String last4, String title,
                         Long amount, String type, String date, String status, String sourceApp,
                         String methodKind, String reason, String eventDirection, String eventAtUtc) {}
    public record ImportInput(String sourceApp, String eventKey, String issuerCode, String last4,
                              String title, Long amount, String type, String date, String eventAtUtc, String eventDirection, String reason) {}
    public record Resolve(String methodId, String reviewedType, String toMethodId, String fromMethodId, String title, String date, Long amount, String category, String existingEntryId, Boolean remember, Boolean bindHint, String memo, Boolean business, String billMonth, String cashDate) {}
    public record Month(List<Entry> transactions, List<Method> methods, List<Import> pending, Map<String,String> categories) {}
    private final JdbcTemplate db;
    private final CommonMapper commonMapper;
    private final GoogleIdTokenVerifier verifier;
    private final SecureRandom random = new SecureRandom();
    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");
    private static final String METHOD = "SELECT PAYMENT_METHOD_ID, METHOD_NAME, METHOD_TYPE, ISSUER_CD, CARD_LAST4, DEFAULT_FUNDING_METHOD_ID, SETTLEMENT_TYPE, PAYMENT_DAY, BILL_CUTOFF_DAY, CUTOFF_MONTHS_BEFORE, DISP_ORD FROM household.HOUSEHOLD_PAYMENT_METHOD ";
    private static final String IMPORT = "SELECT IMPORT_ID, EVENT_KEY, ISSUER_CD, CARD_LAST4, PARTY_LABEL, AMOUNT, EVENT_TYPE, EVENT_AT_UTC, REVIEW_STATUS, TXN_ID, SOURCE_APP, EVENT_DATE, EVENT_DIRECTION, REVIEW_REASON FROM household.HOUSEHOLD_IMPORT ";
    private static final String ENTRY = """
        SELECT T.TXN_ID,T.TXN_DATE,T.DESCRIPTION,T.AMOUNT,T.TXN_TYPE,T.CATEGORY_CD,P.METHOD_NAME,T.CASH_DATE,T.CASH_FLOW,
               T.PAYMENT_METHOD_ID,T.FROM_METHOD_ID,F.METHOD_NAME,T.TO_METHOD_ID,D.METHOD_NAME,T.SOURCE_TYPE,T.MEMO,T.BUSINESS_YN,T.BILL_MONTH
        FROM household.HOUSEHOLD_TXN T
        LEFT JOIN household.HOUSEHOLD_PAYMENT_METHOD P ON P.USER_ID=T.USER_ID AND P.PAYMENT_METHOD_ID=T.PAYMENT_METHOD_ID
        LEFT JOIN household.HOUSEHOLD_PAYMENT_METHOD F ON F.USER_ID=T.USER_ID AND F.PAYMENT_METHOD_ID=T.FROM_METHOD_ID
        LEFT JOIN household.HOUSEHOLD_PAYMENT_METHOD D ON D.USER_ID=T.USER_ID AND D.PAYMENT_METHOD_ID=T.TO_METHOD_ID
        """;
    private static final Set<String> ENTRY_TYPES=Set.of("EXPENSE","REFUND","INCOME","TRANSFER","CARD_PAYMENT");
    private static final Map<String,String> KNOWN_SOURCES=Map.of(
        "com.kbstar.kbbank","KB_BANK","com.kbcard.cxh.appcard","KB_CARD","com.shinhan.sbanking","SHINHAN_BANK");
    private static final Set<String> TYPES = Set.of("EXPENSE","REFUND","INCOME");
    private static final Set<String> METHODS = Set.of("BANK","WALLET","CASH","CREDIT","CHECK","HIPASS");
    private static final String TOKEN_PATTERN = "[A-Za-z0-9_-]{43}";
    public HouseholdAppController(JdbcTemplate db, CommonMapper commonMapper, @Value("${household.app.google-audiences:}") String audiences) throws Exception {
        this.db = db;
        this.commonMapper = commonMapper;
        var ids = Arrays.stream(audiences.split(",")).map(String::strip).filter(s -> !s.isBlank()).toList();
        this.verifier = ids.isEmpty() ? null : new GoogleIdTokenVerifier.Builder(
            GoogleNetHttpTransport.newTrustedTransport(), GsonFactory.getDefaultInstance()).setAudience(ids).build();
    }
    @Configuration(proxyBeanMethods=false)
    @ConditionalOnProperty(name="household.app.enabled", havingValue="true")
    static class AppSecurity {
        @Bean @Order(100)
        SecurityFilterChain householdAppSecurity(HttpSecurity http) throws Exception {
            return http.securityMatcher("/api/household-app/**")
                .csrf(c -> c.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(a -> a.anyRequest().permitAll())
                .build();
        }
    }
    @PostMapping("/auth/google") @Transactional
    public ResponseEntity<Session> login(@RequestBody Login input) {
        if (verifier == null) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        if (input.idToken == null || input.idToken.length() > 8192) throw unauthorized();
        com.google.api.client.googleapis.auth.oauth2.GoogleIdToken google;
        try { google = verifier.verify(input.idToken); }
        catch (Exception e) { throw unauthorized(); }
        if (google == null) throw unauthorized();
        var p = google.getPayload();
        if (!("accounts.google.com".equals(p.getIssuer()) || "https://accounts.google.com".equals(p.getIssuer()))
            || p.getSubject() == null || !p.getSubject().matches("[!-~]{1,255}")) throw unauthorized();
        db.update("""
            INSERT INTO household.HOUSEHOLD_USER (GOOGLE_SUB, EMAIL, USER_NM) VALUES (?,?,?)
            ON DUPLICATE KEY UPDATE EMAIL=COALESCE(?,EMAIL), USER_NM=COALESCE(?,USER_NM)
            """, p.getSubject(), clip(p.getEmail(),254), clip((String)p.get("name"),100),
            clip(p.getEmail(),254), clip((String)p.get("name"),100));
        var user = db.queryForObject("SELECT USER_ID,USER_NM,EMAIL FROM household.HOUSEHOLD_USER WHERE GOOGLE_SUB=?",
            (r,i) -> new User(r.getString(1),r.getString(2),r.getString(3)), p.getSubject());
        var session = tokens(user);
        db.update("""
            INSERT INTO household.HOUSEHOLD_APP_SESSION
            (USER_ID,ACCESS_HASH,REFRESH_HASH,ACCESS_EXPIRES,REFRESH_EXPIRES)
            VALUES (?,?,?,TIMESTAMPADD(MINUTE,15,UTC_TIMESTAMP()),TIMESTAMPADD(DAY,30,UTC_TIMESTAMP()))
            """,Long.valueOf(user.id),hash(session.accessToken),hash(session.refreshToken));
        return secret(session);
    }
    @PostMapping("/auth/refresh") @Transactional
    public ResponseEntity<Session> refresh(@RequestBody Refresh input) {
        var old = tokenHash(input.refreshToken);
        var found = db.query("""
            SELECT S.SESSION_ID,U.USER_ID,U.USER_NM,U.EMAIL
            FROM household.HOUSEHOLD_APP_SESSION S JOIN household.HOUSEHOLD_USER U ON U.USER_ID=S.USER_ID
            WHERE S.REFRESH_HASH=? AND S.REFRESH_EXPIRES>UTC_TIMESTAMP() FOR UPDATE
            """,(r,i) -> Map.entry(r.getLong(1),new User(r.getString(2),r.getString(3),r.getString(4))),old);
        if (found.size()!=1) throw unauthorized();
        var row = found.getFirst(); var next = tokens(row.getValue());
        db.update("""
            UPDATE household.HOUSEHOLD_APP_SESSION SET ACCESS_HASH=?,REFRESH_HASH=?,
              ACCESS_EXPIRES=TIMESTAMPADD(MINUTE,15,UTC_TIMESTAMP()),REFRESH_EXPIRES=TIMESTAMPADD(DAY,30,UTC_TIMESTAMP())
            WHERE SESSION_ID=?
            """,hash(next.accessToken),hash(next.refreshToken),row.getKey());
        return secret(next);
    }
    @PostMapping("/auth/logout") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(@RequestBody Refresh input) {
        db.update("DELETE FROM household.HOUSEHOLD_APP_SESSION WHERE REFRESH_HASH=?",tokenHash(input.refreshToken));
    }
    @GetMapping("/month") @Transactional(readOnly=true)
    public Month month(@RequestHeader(value="Authorization",required=false) String bearer,@RequestParam String month) {
        long owner = owner(bearer);
        if (!month.matches("[1-9][0-9]{3}(0[1-9]|1[0-2])") || month.equals("999912")) throw bad();
        var start=YearMonth.parse(month,DateTimeFormatter.ofPattern("uuuuMM")).atDay(1);
        var end=start.plusMonths(1);
        var entries=db.query(ENTRY+"""
            WHERE T.USER_ID=? AND T.DELETED_AT IS NULL
              AND ((T.TXN_DATE>=? AND T.TXN_DATE<?) OR (T.CASH_DATE>=? AND T.CASH_DATE<?))
            ORDER BY T.TXN_DATE DESC,T.TXN_ID DESC
            """,this::readEntry,owner,start,end,start,end);
        Map<String,String> categories = new LinkedHashMap<>();
        commonMapper.getCommonCodeList("CARD_EXP_CAT").forEach(c -> categories.put(c.getCd(),c.getCdNm()));
        return new Month(entries, methods(owner), pending(owner), categories);
    }

    public record EntryInput(String date,String title,Long amount,String methodId,String type,
                             String toMethodId,String fromMethodId,String category,String cashDate,String billMonth,String memo,Boolean business) {}
    private record EntryBasis(String type,LocalDate date,long methodId,LocalDate cashDate,String flow,
                              Long from,String billMonth,String billSource,String fundingCleared,String memo,String business) {}
    private record Cycle(Integer cutoff,Integer offset) {}

    @PostMapping("/entries") @ResponseStatus(HttpStatus.CREATED) @Transactional
    public Entry createEntry(@RequestHeader(value="Authorization",required=false) String bearer,@RequestBody EntryInput input) {
        return saveEntry(owner(bearer),null,input,"MANUAL");
    }

    @PutMapping("/entries/{id}") @Transactional
    public Entry editEntry(@RequestHeader(value="Authorization",required=false) String bearer,@PathVariable String id,@RequestBody EntryInput input) {
        return saveEntry(owner(bearer),positiveId(id),input,"MANUAL");
    }

    @DeleteMapping("/entries/{id}") @ResponseStatus(HttpStatus.NO_CONTENT) @Transactional
    public void deleteEntry(@RequestHeader(value="Authorization",required=false) String bearer,@PathVariable String id) {
        long owner=owner(bearer), entryId=positiveId(id);
        if(db.update("UPDATE household.HOUSEHOLD_TXN SET DELETED_AT=UTC_TIMESTAMP() WHERE USER_ID=? AND TXN_ID=? AND DELETED_AT IS NULL",owner,entryId)!=1) throw missing();
    }

    private Entry saveEntry(long owner,Long id,EntryInput input,String source) {
        String type=input.type(), title=required(input.title(),200), category=optional(input.category(),30);
        LocalDate date=parseDate(input.date());
        if(type==null || !ENTRY_TYPES.contains(type) || date==null || !validAmount(input.amount())) throw bad();
        long methodId=positiveId(input.methodId());
        boolean transfer="TRANSFER".equals(type), payment="CARD_PAYMENT".equals(type);
        boolean purchase="EXPENSE".equals(type)||"REFUND".equals(type);
        var previous=id==null?null:db.query("""
            SELECT TXN_TYPE,TXN_DATE,PAYMENT_METHOD_ID,CASH_DATE,CASH_FLOW,FROM_METHOD_ID,BILL_MONTH,BILL_SOURCE,FUNDING_CLEARED_YN,MEMO,BUSINESS_YN
            FROM household.HOUSEHOLD_TXN WHERE USER_ID=? AND TXN_ID=? AND DELETED_AT IS NULL FOR UPDATE
            """,(r,i)->new EntryBasis(r.getString(1),r.getObject(2,LocalDate.class),r.getLong(3),r.getObject(4,LocalDate.class),
                r.getString(5),r.getObject(6,Long.class),r.getString(7),r.getString(8),r.getString(9),r.getString(10),r.getString(11)),owner,id).stream().findFirst().orElseThrow(HouseholdAppController::missing);
        boolean same=previous!=null && methodId==previous.methodId() && type.equals(previous.type()) && date.equals(previous.date());
        var selected=db.query(METHOD+" WHERE USER_ID=? AND PAYMENT_METHOD_ID=?"+(previous!=null&&methodId==previous.methodId()?"":" AND ACTIVE_YN='Y'")+" FOR UPDATE",this::readMethod,owner,methodId)
            .stream().findFirst().orElseThrow(HouseholdAppController::missing);
        if(transfer&&!Set.of("BANK","WALLET","CASH").contains(selected.type())) throw bad();
        if(payment&&!"BILLED".equals(selected.settlementType())) throw bad();
        if("INCOME".equals(type)&&"BILLED".equals(selected.settlementType())) throw bad();
        Long to=null,from=null;
        String fundingCleared="N";
        if(transfer) {
            to=positiveId(input.toMethodId()); from=methodId;
            if(to==methodId || input.fromMethodId()!=null) throw bad();
            if(db.queryForList("SELECT PAYMENT_METHOD_ID FROM household.HOUSEHOLD_PAYMENT_METHOD WHERE USER_ID=? AND PAYMENT_METHOD_ID=? AND ACTIVE_YN='Y' AND METHOD_TYPE IN ('BANK','WALLET','CASH')",Long.class,owner,to).isEmpty()) throw missing();
        } else if(input.toMethodId()!=null) throw bad();
        boolean billed=purchase&&"BILLED".equals(selected.settlementType());
        if(payment||purchase&&"CHECK".equals(selected.type())&&!billed) {
            if(input.fromMethodId()!=null) {
                from=activeFunding(owner,input.fromMethodId());
                if(from==null) throw missing();
            } else if(previous!=null&&methodId==previous.methodId()&&type.equals(previous.type())) {
                from=previous.from(); fundingCleared=previous.fundingCleared();
            } else from=activeFunding(owner,selected.defaultFundingMethodId());
            if(payment&&from==null) throw bad();
        } else if(input.fromMethodId()!=null) throw bad();
        LocalDate requestedCash=parseDate(input.cashDate());
        LocalDate cashDate=requestedCash!=null?requestedCash:same?previous.cashDate():billed?null:date;
        if(transfer) cashDate=date;
        if(billed&&requestedCash!=null&&(!same||!Objects.equals(requestedCash,previous.cashDate()))) throw bad();
        String flow=transfer?"INTERNAL":cashDate==null?"NONE":type.equals("REFUND")||type.equals("INCOME")?"IN":"OUT";
        if(same&&requestedCash==null&&!transfer) flow=previous.flow();
        String billMonth=optional(input.billMonth(),6), billSource=null;
        if(billMonth!=null && (!billMonth.matches("[1-9][0-9]{3}(0[1-9]|1[0-2])") || !payment)) throw bad();
        if(payment) {
            billMonth=billMonth!=null?billMonth:same&&previous.billMonth()!=null?previous.billMonth():date.format(DateTimeFormatter.ofPattern("uuuuMM"));
            billSource="MANUAL";
        } else if(billed) {
            if(same){billMonth=previous.billMonth(); billSource=previous.billSource();}
            else {
                var cycle=db.queryForObject("SELECT BILL_CUTOFF_DAY,CUTOFF_MONTHS_BEFORE FROM household.HOUSEHOLD_PAYMENT_METHOD WHERE USER_ID=? AND PAYMENT_METHOD_ID=?", (r,i)->new Cycle(r.getObject(1,Integer.class),r.getObject(2,Integer.class)),owner,methodId);
                if(cycle!=null&&cycle.cutoff()!=null&&cycle.offset()!=null){
                    var month=YearMonth.from(date);
                    if(date.getDayOfMonth()>Math.min(cycle.cutoff(),month.lengthOfMonth())) month=month.plusMonths(1);
                    billMonth=month.plusMonths(cycle.offset()).format(DateTimeFormatter.ofPattern("uuuuMM"));billSource="AUTO";
                }
            }
        }
        String memo=input.memo()==null&&previous!=null?previous.memo():entryMemo(input.memo());
        String business=input.business()==null&&previous!=null?previous.business():Boolean.TRUE.equals(input.business())?"Y":"N";
        if(business==null)business="N";
        if(id==null) {
            id=insertKey("TXN_ID", """
                INSERT INTO household.HOUSEHOLD_TXN (USER_ID,TXN_TYPE,TXN_DATE,DESCRIPTION,AMOUNT,PAYMENT_METHOD_ID,
                    CASH_DATE,CASH_FLOW,FROM_METHOD_ID,TO_METHOD_ID,CATEGORY_CD,BILL_MONTH,BILL_SOURCE,FUNDING_CLEARED_YN,SOURCE_TYPE,MEMO,BUSINESS_YN)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                """,owner,type,date,title,input.amount(),methodId,cashDate,flow,from,to,category,billMonth,billSource,fundingCleared,source,memo,business);
        } else {
            db.update("""
                UPDATE household.HOUSEHOLD_TXN SET TXN_TYPE=?,TXN_DATE=?,DESCRIPTION=?,AMOUNT=?,PAYMENT_METHOD_ID=?,
                    CASH_DATE=?,CASH_FLOW=?,FROM_METHOD_ID=?,TO_METHOD_ID=?,CATEGORY_CD=?,BILL_MONTH=?,BILL_SOURCE=?,FUNDING_CLEARED_YN=?,MEMO=?,BUSINESS_YN=?
                WHERE USER_ID=? AND TXN_ID=? AND DELETED_AT IS NULL
                """,type,date,title,input.amount(),methodId,cashDate,flow,from,to,category,billMonth,billSource,fundingCleared,memo,business,owner,id);
        }
        return db.queryForObject(ENTRY+" WHERE T.USER_ID=? AND T.TXN_ID=? AND T.DELETED_AT IS NULL",this::readEntry,owner,id);
    }

    private Entry readEntry(java.sql.ResultSet r,int i)throws java.sql.SQLException {
        return new Entry(r.getString(1),r.getString(2),r.getString(3),r.getLong(4),r.getString(5),r.getString(6),
            r.getString(7),r.getString(8),r.getString(9),r.getString(10),r.getString(11),r.getString(12),r.getString(13),r.getString(14),r.getString(15),r.getString(16),"Y".equals(r.getString(17)),r.getString(18));
    }

    public record ManualTransfer(String date,String title,Long amount,String methodId,String toMethodId,String type) {}

    @PostMapping("/entries/transfers") @ResponseStatus(HttpStatus.CREATED) @Transactional
    public Entry addManualTransfer(@RequestHeader(value="Authorization",required=false) String bearer,
                                   @RequestBody ManualTransfer input) {
        long owner=owner(bearer);
        boolean internal="TRANSFER".equals(input.type());
        if(!internal && !"EXPENSE".equals(input.type()) && !"INCOME".equals(input.type())) throw bad();
        var date=parseDate(input.date());
        String title=optional(input.title(),200);
        Long amount=input.amount();
        if(date==null || title==null || amount==null || amount<1 || amount>999999999999999L) throw bad();
        long from=positiveId(input.methodId());
        Long to=internal?positiveId(input.toMethodId()):null;
        if(to!=null && to==from || !internal && input.toMethodId()!=null) throw bad();
        var methods=db.query(METHOD+" WHERE USER_ID=? AND ACTIVE_YN='Y' AND METHOD_TYPE='BANK' AND PAYMENT_METHOD_ID IN (?,?) ORDER BY PAYMENT_METHOD_ID FOR UPDATE",this::readMethod,owner,from,to==null?from:to);
        if(methods.size()!=(internal?2:1)) throw missing();
        var fromMethod=methods.stream().filter(x->Long.toString(from).equals(x.id())).findFirst().orElseThrow(HouseholdAppController::missing);
        String flow=internal?"INTERNAL":"INCOME".equals(input.type())?"IN":"OUT";
        long id=insertKey("TXN_ID", """
            INSERT INTO household.HOUSEHOLD_TXN
            (USER_ID,TXN_TYPE,TXN_DATE,CASH_DATE,CASH_FLOW,PAYMENT_METHOD_ID,AMOUNT,DESCRIPTION,FROM_METHOD_ID,TO_METHOD_ID,SOURCE_TYPE)
            VALUES (?,?,?,?,?,?,?,?,?,?,'MANUAL')
            """,owner,input.type(),date,date,flow,from,amount,title,internal?from:null,to);
        return new Entry(Long.toString(id),date.toString(),title,amount,input.type(),null,fromMethod.name(),date.toString(),flow,fromMethod.id(),internal?fromMethod.id():null,internal?fromMethod.name():null,to==null?null:to.toString(),to==null?null:methods.stream().filter(x->to.toString().equals(x.id())).findFirst().map(Method::name).orElse(null),"MANUAL",null,false,null);
    }

    public record EntryTitle(String title) {}

    @PatchMapping("/entries/{id}/title") @ResponseStatus(HttpStatus.NO_CONTENT) @Transactional
    public void renameEntry(@RequestHeader(value="Authorization",required=false) String bearer,
                            @PathVariable String id,@RequestBody EntryTitle input) {
        long owner=owner(bearer), entryId=positiveId(id);
        String title=optional(input.title(),200);
        if(title==null) throw bad();
        var rows=db.queryForList("""
            SELECT TXN_ID FROM household.HOUSEHOLD_TXN
            WHERE USER_ID=? AND TXN_ID=? AND DELETED_AT IS NULL FOR UPDATE
            """,Long.class,owner,entryId);
        if(rows.isEmpty()) throw missing();
        db.update("""
            UPDATE household.HOUSEHOLD_TXN SET DESCRIPTION=?
            WHERE USER_ID=? AND TXN_ID=? AND DELETED_AT IS NULL
            """,title,owner,entryId);
    }

    @PutMapping("/entries/{id}/funding") @ResponseStatus(HttpStatus.NO_CONTENT) @Transactional
    public void setFunding(@RequestHeader(value="Authorization",required=false) String bearer,
                           @PathVariable String id,@RequestBody Funding input) {
        long owner=owner(bearer), entryId=positiveId(id);
        Long bank=input.fromMethodId()==null?null:positiveId(input.fromMethodId());
        if(bank!=null && db.queryForList("""
            SELECT PAYMENT_METHOD_ID FROM household.HOUSEHOLD_PAYMENT_METHOD
            WHERE USER_ID=? AND PAYMENT_METHOD_ID=? AND METHOD_TYPE='BANK' AND ACTIVE_YN='Y'
            """,Long.class,owner,bank).isEmpty()) throw missing();
        if(db.queryForList("""
            SELECT TXN_ID FROM household.HOUSEHOLD_TXN
            WHERE USER_ID=? AND TXN_ID=? AND DELETED_AT IS NULL AND (TXN_TYPE='CARD_PAYMENT' OR (TXN_TYPE IN ('EXPENSE','REFUND') AND CASH_FLOW IN ('IN','OUT') AND EXISTS (SELECT 1 FROM household.HOUSEHOLD_PAYMENT_METHOD C WHERE C.USER_ID=HOUSEHOLD_TXN.USER_ID AND C.PAYMENT_METHOD_ID=HOUSEHOLD_TXN.PAYMENT_METHOD_ID AND C.METHOD_TYPE='CHECK'))) FOR UPDATE
            """,Long.class,owner,entryId).isEmpty()) throw missing();
        db.update("""
            UPDATE household.HOUSEHOLD_TXN SET FROM_METHOD_ID=?, FUNDING_CLEARED_YN=?
            WHERE USER_ID=? AND TXN_ID=? AND DELETED_AT IS NULL AND (TXN_TYPE='CARD_PAYMENT' OR (TXN_TYPE IN ('EXPENSE','REFUND') AND CASH_FLOW IN ('IN','OUT') AND EXISTS (SELECT 1 FROM household.HOUSEHOLD_PAYMENT_METHOD C WHERE C.USER_ID=HOUSEHOLD_TXN.USER_ID AND C.PAYMENT_METHOD_ID=HOUSEHOLD_TXN.PAYMENT_METHOD_ID AND C.METHOD_TYPE='CHECK')))
            """,bank,bank==null?"Y":"N",owner,entryId);
    }

    @PatchMapping("/methods/{id}/default-funding") @Transactional
    public DefaultFundingResult setDefaultFunding(@RequestHeader(value="Authorization",required=false) String bearer,
                                                  @PathVariable String id,@RequestBody DefaultFunding input) {
        long owner=owner(bearer), cardId=positiveId(id);
        var rows=db.query(METHOD+" WHERE USER_ID=? AND PAYMENT_METHOD_ID=? AND ACTIVE_YN='Y' FOR UPDATE",this::readMethod,owner,cardId);
        if(rows.isEmpty()) throw missing();
        var card=rows.getFirst();
        if(!Set.of("CREDIT","CHECK","HIPASS").contains(card.type)) throw bad();
        Long bank=activeFunding(owner,input.fundingMethodId);
        if(input.fundingMethodId!=null && bank==null) throw missing();
        if(bank==null && Boolean.TRUE.equals(input.applyToExisting)) throw bad();
        db.update("UPDATE household.HOUSEHOLD_PAYMENT_METHOD SET DEFAULT_FUNDING_METHOD_ID=? WHERE USER_ID=? AND PAYMENT_METHOD_ID=?",bank,owner,cardId);
        int count=bank!=null && Boolean.TRUE.equals(input.applyToExisting)? db.update("""
            UPDATE household.HOUSEHOLD_TXN SET FROM_METHOD_ID=?
            WHERE USER_ID=? AND PAYMENT_METHOD_ID=? AND DELETED_AT IS NULL
              AND FROM_METHOD_ID IS NULL AND FUNDING_CLEARED_YN='N' AND CASH_DATE IS NOT NULL
              AND (TXN_TYPE='CARD_PAYMENT' OR (?='CHECK' AND TXN_TYPE IN ('EXPENSE','REFUND') AND CASH_FLOW IN ('IN','OUT')))
            """,bank,owner,cardId,card.type):0;
        return new DefaultFundingResult(new Method(card.id,card.name,card.type,card.issuerCode,card.last4,
            bank==null?null:bank.toString(),card.settlementType,card.paymentDay,card.cutoffDay,card.monthsBefore,card.displayOrder),count);
    }

    Long activeFunding(long owner,String bank) {
        if(bank==null)return null;
        return db.queryForList("""
            SELECT PAYMENT_METHOD_ID FROM household.HOUSEHOLD_PAYMENT_METHOD
            WHERE USER_ID=? AND PAYMENT_METHOD_ID=? AND METHOD_TYPE='BANK' AND ACTIVE_YN='Y'
            """,Long.class,owner,positiveId(bank)).stream().findFirst().orElse(null);
    }

    public record MethodAlias(String name,String issuerCode,String last4,Integer paymentDay,Integer cutoffDay,Integer monthsBefore,Integer displayOrder,Boolean clearBillingCycle) {}

    @PostMapping("/methods") @Transactional
    public Method method(@RequestHeader(value="Authorization",required=false) String bearer,@RequestBody Method input) {
        long owner=owner(bearer);
        if (input.type==null || !METHODS.contains(input.type)) throw bad();
        String name=required(input.name,100), issuer=code(input.issuerCode), suffix=maskedSuffix(input.last4,"BANK".equals(input.type)||"WALLET".equals(input.type));
        String settlement=cycleSettlement(input.type,input.paymentDay,input.cutoffDay,input.monthsBefore,input.displayOrder);
        int order=input.displayOrder==null?0:input.displayOrder;
        long id=insertKey("PAYMENT_METHOD_ID", """
            INSERT INTO household.HOUSEHOLD_PAYMENT_METHOD (USER_ID,METHOD_NAME,METHOD_TYPE,SETTLEMENT_TYPE,ISSUER_CD,CARD_LAST4,PAYMENT_DAY,BILL_CUTOFF_DAY,CUTOFF_MONTHS_BEFORE,DISP_ORD)
            VALUES (?,?,?,?,?,?,?,?,?,?)
            """,owner,name,input.type,settlement,issuer,suffix,input.paymentDay,input.cutoffDay,input.monthsBefore,order);
        // Review earlier unbound notices rather than guessing that newly entered digits identify them.
        return new Method(Long.toString(id),name,input.type,issuer,suffix,null,settlement,input.paymentDay,input.cutoffDay,input.monthsBefore,order);
    }

    @PutMapping("/methods/{id}") @Transactional
    public Method updateAlias(@RequestHeader(value="Authorization",required=false) String bearer,@PathVariable String id,@RequestBody MethodAlias input) {
        long owner=owner(bearer), mid=positiveId(id);
        var method=methodForLock(owner,mid);
        String name=required(input.name(),100), issuer=input.issuerCode()==null?method.issuerCode():code(input.issuerCode());
        String suffix=input.last4()==null?method.last4():maskedSuffix(input.last4(),isAccount(method.type()));
        boolean clear=Boolean.TRUE.equals(input.clearBillingCycle());
        Integer payment=clear?null:input.paymentDay()==null?method.paymentDay():input.paymentDay();
        Integer cutoff=clear?null:input.cutoffDay()==null?method.cutoffDay():input.cutoffDay();
        Integer offset=clear?null:input.monthsBefore()==null?method.monthsBefore():input.monthsBefore();
        Integer order=input.displayOrder()==null?method.displayOrder():input.displayOrder();
        String settlement=cycleSettlement(method.type(),payment,cutoff,offset,order);
        db.update("""
            UPDATE household.HOUSEHOLD_PAYMENT_METHOD SET METHOD_NAME=?,ISSUER_CD=?,CARD_LAST4=?,SETTLEMENT_TYPE=?,
            PAYMENT_DAY=?,BILL_CUTOFF_DAY=?,CUTOFF_MONTHS_BEFORE=?,DISP_ORD=COALESCE(?,DISP_ORD) WHERE USER_ID=? AND PAYMENT_METHOD_ID=?
            """,name,issuer,suffix,settlement,payment,cutoff,offset,order,owner,mid);
        if(!Objects.equals(method.issuerCode(),issuer)||!Objects.equals(method.last4(),suffix)) clearMethodRules(owner,mid);
        return new Method(Long.toString(mid),name,method.type(),issuer,suffix,method.defaultFundingMethodId(),settlement,payment,cutoff,offset,order);
    }

    @PostMapping("/imports") @Transactional
    public Import ingest(@RequestHeader(value="Authorization",required=false) String bearer,@RequestBody ImportInput input) {
        long owner=owner(bearer);
        if(input.sourceApp==null || !input.sourceApp.matches("[A-Za-z][A-Za-z0-9_.]{0,99}") ||
           input.eventKey==null || !input.eventKey.matches("[0-9a-f]{64}") ||
           input.type==null || !(ENTRY_TYPES.contains(input.type)||"UNKNOWN".equals(input.type))) throw bad();
        if(input.amount!=null&&!validAmount(input.amount)) throw bad();
        String kind=sourceKind(input.sourceApp), issuer=code(input.issuerCode);
        var expectedIssuer=KNOWN_SOURCES.get(input.sourceApp);
        if(expectedIssuer!=null && issuer!=null && !expectedIssuer.equals(issuer)) throw bad();
        if(expectedIssuer!=null) issuer=expectedIssuer;
        String suffix=maskedSuffix(input.last4,"BANK".equals(kind));
        String direction=optional(input.eventDirection,3);
        if(direction!=null&&!Set.of("IN","OUT").contains(direction))throw bad();
        String reason=optional(input.reason,40);
        if(reason!=null&&!reason.matches("[A-Z0-9_]{1,40}"))throw bad();
        var day=parseDate(input.date);
        LocalDateTime exactUtc=null;
        if(input.eventAtUtc!=null&&!input.eventAtUtc.isBlank()) {
            try {exactUtc=LocalDateTime.ofInstant(Instant.parse(input.eventAtUtc),ZoneOffset.UTC);}
            catch(DateTimeException e){throw bad();}
        }
        if(day==null&&exactUtc!=null) day=exactUtc.atZone(ZoneOffset.UTC).withZoneSameInstant(KOREA).toLocalDate();
        if(day!=null&&day.getYear()<1000)throw bad();
        var utc=exactUtc!=null?exactUtc:day==null?null:day.atStartOfDay(KOREA).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
        db.update("""
            INSERT INTO household.HOUSEHOLD_IMPORT
            (USER_ID,SOURCE_APP,EVENT_KEY,EVENT_TYPE,EVENT_AT_UTC,ISSUER_CD,CARD_LAST4,PARTY_LABEL,AMOUNT,EVENT_DATE,EVENT_DIRECTION,REVIEW_REASON)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE IMPORT_ID=IMPORT_ID
            """,owner,input.sourceApp,input.eventKey,input.type,utc,issuer,suffix,optional(input.title,200),input.amount,day,direction,reason);
        var entry=db.query(IMPORT+" WHERE USER_ID=? AND SOURCE_APP=? AND EVENT_KEY=? FOR UPDATE",this::readImport,owner,input.sourceApp,input.eventKey).getFirst();
        if(!"PENDING".equals(entry.status())||entry.reason()!=null) return entry;
        if(entry.methodKind()==null || entry.issuerCode()==null || entry.last4()==null) return markReason(owner,entry,"METHOD_UNKNOWN");
        var matches=matching(owner,entry.issuerCode(),entry.last4(),entry.methodKind());
        if(matches.size()!=1) return markReason(owner,entry,matches.isEmpty()?"METHOD_UNLINKED":"METHOD_COLLISION");
        var method=matches.getFirst();
        if(entry.amount()==null||entry.date()==null||entry.title()==null) return markReason(owner,entry,"FIELDS_MISSING");
        String postedType=null;
        if("CARD".equals(entry.methodKind()) && "EXPENSE".equals(entry.type())) postedType="EXPENSE";
        if("BANK".equals(entry.methodKind()) && "TRANSFER".equals(entry.type()) && entry.eventDirection()!=null) {
            postedType=db.queryForList("""
                SELECT TXN_TYPE FROM household.HOUSEHOLD_IMPORT_RULE
                WHERE USER_ID=? AND PAYMENT_METHOD_ID=? AND SOURCE_APP=? AND ISSUER_CD=? AND MASKED_SUFFIX=?
                   AND EVENT_DIRECTION=? AND PARTY_HASH=?
                """,String.class,owner,positiveId(method.id()),entry.sourceApp(),entry.issuerCode(),entry.last4(),
                entry.eventDirection(),partyHash(entry.title())).stream().findFirst().orElse(null);
        }
        if(postedType==null) return markReason(owner,entry,"REFUND".equals(entry.type())?"REFUND_REVIEW":"CLASSIFICATION_REQUIRED");
        if(duplicateCandidate(owner,method.id(),postedType,entry.date(),entry.amount(),entry.title()))return markReason(owner,entry,"DUPLICATE_CANDIDATE");
        return link(owner,entry,saveEntry(owner,null,new EntryInput(entry.date(),entry.title(),entry.amount(),method.id(),postedType,null,null,null,null,null,null,null),"MOBILE").id());
    }

    @PostMapping("/imports/{id}/resolve") @Transactional
    public Import resolve(@RequestHeader(value="Authorization",required=false) String bearer,@PathVariable long id,@RequestBody Resolve input) {
        long owner=owner(bearer);
        var rows=db.query(IMPORT+" WHERE USER_ID=? AND IMPORT_ID=? FOR UPDATE",this::readImport,owner,id);
        if(rows.isEmpty()) throw missing();
        var entry=rows.getFirst();
        if("IGNORE".equals(input.reviewedType())) {
            if(!"PENDING".equals(entry.status())) throw new ResponseStatusException(HttpStatus.CONFLICT);
            db.update("UPDATE household.HOUSEHOLD_IMPORT SET REVIEW_STATUS='IGNORED' WHERE USER_ID=? AND IMPORT_ID=? AND TXN_ID IS NULL",owner,id);
            return state(entry,"IGNORED",entry.reason());
        }
        if("LINKED".equals(entry.status())) return retryLinked(owner,entry,input);
        if(!"PENDING".equals(entry.status())) throw new ResponseStatusException(HttpStatus.CONFLICT);
        if(input.existingEntryId()!=null) {
            long existing=positiveId(input.existingEntryId());
            var target=db.query(ENTRY+" WHERE T.USER_ID=? AND T.TXN_ID=? AND T.DELETED_AT IS NULL FOR UPDATE",this::readEntry,owner,existing)
                .stream().findFirst().orElseThrow(HouseholdAppController::missing);
            if(entry.amount()==null||entry.amount()!=target.amount()||entry.date()==null||
                !(entry.date().equals(target.date())||entry.date().equals(target.cashDate())))throw bad();
            if("CARD".equals(entry.methodKind()) && (!TYPES.contains(target.type()) ||
                (TYPES.contains(entry.type())&&!entry.type().equals(target.type())))) throw bad();
            return link(owner,entry,target.id());
        }
        String type=input.reviewedType();
        if(type==null && "CARD".equals(entry.methodKind()) && TYPES.contains(entry.type())) type=entry.type();
        if(type==null && entry.methodKind()==null && TYPES.contains(entry.type())) type=entry.type();
        if(type==null)throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY);
        if(!ENTRY_TYPES.contains(type))throw bad();
        var selected=methodForLock(owner,positiveId(input.methodId()));
        if(!"CARD_PAYMENT".equals(type)&&!"TRANSFER".equals(type) && entry.methodKind()!=null
            && !("BANK".equals(entry.methodKind()) ? isAccount(selected.type()) : isCard(selected.type()))) throw bad();
        if(Boolean.TRUE.equals(input.bindHint())) selected=bindHint(owner,entry,selected,type);
        String title=input.title()!=null?required(input.title(),200):entry.title();
        if(title==null) title=switch(type){case "INCOME"->"은행 입금";case "EXPENSE"->"은행 출금";
            case "REFUND"->"은행 환불";case "CARD_PAYMENT"->"카드 대금";default->"내 돈 이동";};
        String date=input.date()!=null?input.date():entry.date();
        Long amount=input.amount()!=null?input.amount():entry.amount();
        if(date==null||amount==null)throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY);
        boolean remember=Boolean.TRUE.equals(input.remember());
        if(remember) {
            if(!"BANK".equals(entry.methodKind())||!isAccount(selected.type())||entry.title()==null||entry.last4()==null
               ||entry.eventDirection()==null||!"TRANSFER".equals(entry.type())||!Set.of("INCOME","EXPENSE").contains(type)
               ||!("INCOME".equals(type)?"IN":"OUT").equals(entry.eventDirection())
               ||!Objects.equals(entry.issuerCode(),selected.issuerCode())||!Objects.equals(entry.last4(),selected.last4())
               ||matching(owner,entry.issuerCode(),entry.last4(),"BANK").size()!=1)throw bad();
            db.update("""
                INSERT INTO household.HOUSEHOLD_IMPORT_RULE
                  (USER_ID,PAYMENT_METHOD_ID,SOURCE_APP,ISSUER_CD,MASKED_SUFFIX,EVENT_DIRECTION,PARTY_HASH,TXN_TYPE)
                VALUES (?,?,?,?,?,?,?,?)
                ON DUPLICATE KEY UPDATE TXN_TYPE=VALUES(TXN_TYPE)
                """,owner,positiveId(selected.id()),entry.sourceApp(),entry.issuerCode(),entry.last4(),entry.eventDirection(),partyHash(entry.title()),type);
        }
        var saved=saveEntry(owner,null,new EntryInput(date,title,amount,selected.id(),type,input.toMethodId(),input.fromMethodId(),input.category(),input.cashDate(),input.billMonth(),input.memo(),input.business()),"MOBILE");
        return link(owner,entry,saved.id());
    }

    private Import retryLinked(long owner,Import entry,Resolve input) {
        var linked=db.query(ENTRY+"""
            JOIN household.HOUSEHOLD_IMPORT I ON I.USER_ID=T.USER_ID AND I.TXN_ID=T.TXN_ID
            WHERE T.USER_ID=? AND I.IMPORT_ID=? AND T.DELETED_AT IS NULL FOR UPDATE
            """,this::readEntry,owner,positiveId(entry.id())).stream().findFirst().orElse(null);
        if(linked==null
           || input.existingEntryId()!=null && positiveId(input.existingEntryId())!=positiveId(linked.id())
           || input.methodId()!=null && !Objects.equals(Long.toString(positiveId(input.methodId())),linked.methodId())
           || input.toMethodId()!=null && !Objects.equals(Long.toString(positiveId(input.toMethodId())),linked.toMethodId())
           || input.fromMethodId()!=null && !Objects.equals(Long.toString(positiveId(input.fromMethodId())),linked.fromMethodId())
           || input.reviewedType()!=null && !Objects.equals(input.reviewedType(),linked.type())
           || input.date()!=null && !Objects.equals(input.date(),linked.date())
           || input.cashDate()!=null && !Objects.equals(input.cashDate(),linked.cashDate())
           || input.title()!=null && !Objects.equals(input.title().strip(),linked.title())
           || input.amount()!=null && input.amount()!=linked.amount()
           || input.category()!=null && !Objects.equals(optional(input.category(),30),linked.category())
           || input.memo()!=null && !Objects.equals(entryMemo(input.memo()),linked.memo())
           || input.business()!=null && input.business()!=linked.business()
           || input.billMonth()!=null && !Objects.equals(input.billMonth(),linked.billMonth()))
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        return entry;
    }

    private Method bindHint(long owner,Import entry,Method selected,String type) {
        if(!TYPES.contains(type)||entry.methodKind()==null||entry.issuerCode()==null||entry.last4()==null)
            throw bad();
        if(selected.issuerCode()!=null&&!selected.issuerCode().equals(entry.issuerCode())||
           selected.last4()!=null&&!selected.last4().equals(entry.last4()))throw bad();
        if(matching(owner,entry.issuerCode(),entry.last4(),entry.methodKind()).stream().anyMatch(m->!m.id().equals(selected.id())))
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        db.update("UPDATE household.HOUSEHOLD_PAYMENT_METHOD SET ISSUER_CD=?,CARD_LAST4=? WHERE USER_ID=? AND PAYMENT_METHOD_ID=?",
            entry.issuerCode(),entry.last4(),owner,positiveId(selected.id()));
        return new Method(selected.id(),selected.name(),selected.type(),entry.issuerCode(),entry.last4(),selected.defaultFundingMethodId(),selected.settlementType(),selected.paymentDay(),selected.cutoffDay(),selected.monthsBefore(),selected.displayOrder());
    }
    private long insertKey(String column,String sql,Object... args) {
        var holder=new org.springframework.jdbc.support.GeneratedKeyHolder();
        db.update(connection->{
            var statement=connection.prepareStatement(sql,new String[]{column});
            for(int i=0;i<args.length;i++)statement.setObject(i+1,args[i]);
            return statement;
        },holder);
        return Objects.requireNonNull(holder.getKey(),"Missing generated household ID").longValue();
    }

    List<Import> pending(long owner) {
        return db.query(IMPORT+" WHERE USER_ID=? AND REVIEW_STATUS='PENDING' ORDER BY IMPORT_ID DESC LIMIT 100",this::readImport,owner);
    }
    private Method methodForLock(long owner,long id) {
        return db.query(METHOD+" WHERE USER_ID=? AND ACTIVE_YN='Y' AND PAYMENT_METHOD_ID=? FOR UPDATE",this::readMethod,owner,id)
            .stream().findFirst().orElseThrow(HouseholdAppController::missing);
    }
    void clearMethodRules(long owner,long methodId) {
        db.update("DELETE FROM household.HOUSEHOLD_IMPORT_RULE WHERE USER_ID=? AND PAYMENT_METHOD_ID=?",owner,methodId);
    }
    private List<Method> matching(long owner,String issuer,String suffix,String kind) {
        String types="BANK".equals(kind)?"('BANK','WALLET')":"('CREDIT','CHECK','HIPASS')";
        return db.query(METHOD+" WHERE USER_ID=? AND ACTIVE_YN='Y' AND ISSUER_CD=? AND CARD_LAST4=? AND METHOD_TYPE IN "+
            types+" ORDER BY PAYMENT_METHOD_ID LIMIT 2 FOR UPDATE",this::readMethod,owner,issuer,suffix);
    }
    private boolean duplicateCandidate(long owner,String methodId,String type,String date,long amount,String title) {
        return !db.queryForList("""
            SELECT TXN_ID FROM household.HOUSEHOLD_TXN
            WHERE USER_ID=? AND PAYMENT_METHOD_ID=? AND TXN_DATE=? AND AMOUNT=? AND DESCRIPTION=? AND TXN_TYPE=? AND DELETED_AT IS NULL
            LIMIT 1
            """,Long.class,owner,positiveId(methodId),parseDate(date),amount,title,type).isEmpty();
    }
    private Import markReason(long owner,Import entry,String reason) {
        db.update("UPDATE household.HOUSEHOLD_IMPORT SET REVIEW_REASON=? WHERE USER_ID=? AND IMPORT_ID=? AND REVIEW_STATUS='PENDING'",
            reason,owner,positiveId(entry.id()));
        return state(entry,entry.status(),reason);
    }
    private Import link(long owner,Import entry,String txn) {
        if(db.update("UPDATE household.HOUSEHOLD_IMPORT SET TXN_ID=?,REVIEW_STATUS='LINKED' WHERE USER_ID=? AND IMPORT_ID=? AND REVIEW_STATUS='PENDING' AND TXN_ID IS NULL",positiveId(txn),owner,positiveId(entry.id()))!=1)
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        return state(entry,"LINKED",entry.reason());
    }
    private static Import state(Import i,String status,String reason) {
        return new Import(i.id(),i.eventKey(),i.issuerCode(),i.last4(),i.title(),i.amount(),i.type(),i.date(),status,
            i.sourceApp(),i.methodKind(),reason,i.eventDirection(),i.eventAtUtc());
    }
    private static String sourceKind(String app) {
        if(app==null)return null;
        String issuer=KNOWN_SOURCES.get(app);
        return issuer==null?null:issuer.endsWith("_BANK")?"BANK":"CARD";
    }
    private static boolean isAccount(String type){return "BANK".equals(type)||"WALLET".equals(type);}
    private static boolean isCard(String type){return Set.of("CREDIT","CHECK","HIPASS").contains(type);}
    private static boolean validAmount(Long amount){return amount!=null&&amount>0&&amount<=999999999999999L;}
    static String maskedSuffix(String s,boolean bank) {
        if(s==null||s.isBlank())return null;
        if(!(bank?s.matches("[0-9]{3,4}"):s.matches("[0-9]{4}")))throw bad();
        return s;
    }
    private static String partyHash(String value) {return hash(value.strip().toLowerCase(Locale.ROOT),StandardCharsets.UTF_8);}

    private List<Method> methods(long owner) {
        return db.query(METHOD+" WHERE USER_ID=? AND ACTIVE_YN='Y' ORDER BY DISP_ORD,PAYMENT_METHOD_ID",this::readMethod,owner);
    }
    private Method readMethod(java.sql.ResultSet r,int i) throws java.sql.SQLException {
        var suffix=r.getString(5);
        return new Method(r.getString(1),r.getString(2),r.getString(3),r.getString(4),suffix==null?null:suffix.strip(),r.getString(6),r.getString(7),r.getObject(8,Integer.class),r.getObject(9,Integer.class),r.getObject(10,Integer.class),r.getObject(11,Integer.class));
    }
    private Import readImport(java.sql.ResultSet r,int i) throws java.sql.SQLException {
        LocalDateTime utc=r.getObject(8,LocalDateTime.class);
        var date=r.getObject(12,LocalDate.class);
        if(date==null&&utc!=null) date=utc.atZone(ZoneOffset.UTC).withZoneSameInstant(KOREA).toLocalDate();
        String app=r.getString(11), suffix=r.getString(4);
        return new Import(r.getString(1),r.getString(2),r.getString(3),suffix==null?null:suffix.strip(),r.getString(5),
            r.getObject(6,Long.class),r.getString(7),date==null?null:date.toString(),r.getString(9),
            app,sourceKind(app),r.getString(14),r.getString(13),utc==null?null:utc.toInstant(ZoneOffset.UTC).toString());
    }
    long owner(String bearer) {
        if(bearer==null || !bearer.startsWith("Bearer ")) throw unauthorized();
        var owners=db.query("SELECT USER_ID FROM household.HOUSEHOLD_APP_SESSION WHERE ACCESS_HASH=? AND ACCESS_EXPIRES>UTC_TIMESTAMP() AND REFRESH_EXPIRES>UTC_TIMESTAMP()",
            (r,i)->r.getLong(1),tokenHash(bearer.substring(7)));
        if(owners.size()!=1) throw unauthorized(); return owners.getFirst();
    }
    private Session tokens(User u) { return new Session(randomToken(),randomToken(),u); }
    private String randomToken() { byte[] bytes=new byte[32]; random.nextBytes(bytes); return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes); }
    private static ResponseEntity<Session> secret(Session s) { return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(s);}
    private static String tokenHash(String s) { if(s==null || !s.matches(TOKEN_PATTERN)) throw unauthorized(); return hash(s);}
    private static String hash(String s) {return hash(s,StandardCharsets.US_ASCII);}
    private static String hash(String s,java.nio.charset.Charset charset) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(charset))); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
    private static String cycleSettlement(String type,Integer payment,Integer cutoff,Integer offset,Integer order) {
        if(order!=null&&order<0)throw bad();
        boolean set=payment!=null||cutoff!=null||offset!=null;
        if(set&&(!isCard(type)||payment==null||payment<1||payment>31||cutoff==null||cutoff<1||cutoff>31||offset==null||offset<0||offset>1))throw bad();
        return set||isBilled(type)?"BILLED":"IMMEDIATE";
    }
    private static boolean isBilled(String t) { return "CREDIT".equals(t)||"HIPASS".equals(t); }
    static String code(String s) { if(s==null||s.isBlank())return null; if(!s.matches("[A-Z0-9_]{1,30}")) throw bad(); return s; }
    private static String required(String s,int max) { String value=optional(s,max); if(value==null)throw bad(); return value; }
    private static String optional(String s,int max) { if(s==null||s.isBlank())return null; s=s.strip(); if(s.length()>max||s.chars().anyMatch(Character::isISOControl))throw bad(); return s; }
    private static String entryMemo(String memo) {
        if(memo==null||memo.isBlank())return null;
        if(memo.length()>500||memo.chars().anyMatch(c->Character.isISOControl(c)&&c!=10&&c!=13&&c!=9))throw bad();
        return memo;
    }
    private static String clip(String s,int max) { return s==null?null:s.substring(0,Math.min(max,s.length())); }
    private static long positiveId(String s) { try { long id=Long.parseLong(s); if(id<=0)throw bad(); return id; } catch (NumberFormatException e) { throw bad(); } }
    private static LocalDate parseDate(String s) {
        if(s==null || s.isBlank())return null;
        try { if(!s.matches("[1-9][0-9]{3}-[0-9]{2}-[0-9]{2}")) throw bad(); return LocalDate.parse(s); }
        catch(DateTimeException e) { throw bad(); }
    }
    private static ResponseStatusException bad(){return new ResponseStatusException(HttpStatus.BAD_REQUEST);}
    private static ResponseStatusException unauthorized(){return new ResponseStatusException(HttpStatus.UNAUTHORIZED);}
    private static ResponseStatusException missing(){return new ResponseStatusException(HttpStatus.NOT_FOUND);}
}
