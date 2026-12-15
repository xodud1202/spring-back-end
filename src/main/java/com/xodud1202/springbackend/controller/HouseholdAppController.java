package com.xodud1202.springbackend.controller;

import com.google.api.client.googleapis.auth.oauth2.GoogleIdTokenVerifier;
import com.google.api.client.googleapis.javanet.GoogleNetHttpTransport;
import com.google.api.client.json.gson.GsonFactory;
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
    public record Method(String id, String name, String type, String issuerCode, String last4, String defaultFundingMethodId, @com.fasterxml.jackson.annotation.JsonIgnore String settlementType) {}
    public record Entry(String id, String date, String title, long amount, String type, String category,
                        String method, String cashDate, String cashFlow, String methodId, String fromMethodId, String fromMethod) {}
    public record Funding(String fromMethodId) {}
    public record DefaultFunding(String fundingMethodId, Boolean applyToExisting) {}
    public record DefaultFundingResult(Method method, int updatedCount) {}
    public record Import(String id, String eventKey, String issuerCode, String last4, String title,
                         Long amount, String type, String date, String status) {}
    public record ImportInput(String sourceApp, String eventKey, String issuerCode, String last4,
                              String title, Long amount, String type, String date) {}
    public record Resolve(String methodId, String reviewedType) {}
    public record Month(List<Entry> transactions, List<Method> methods, List<Import> pending) {}
    private final JdbcTemplate db;
    private final GoogleIdTokenVerifier verifier;
    private final SecureRandom random = new SecureRandom();
    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");
    private static final String METHOD = "SELECT PAYMENT_METHOD_ID, METHOD_NAME, METHOD_TYPE, ISSUER_CD, CARD_LAST4, DEFAULT_FUNDING_METHOD_ID, SETTLEMENT_TYPE FROM household.HOUSEHOLD_PAYMENT_METHOD ";
    private static final String IMPORT = "SELECT IMPORT_ID, EVENT_KEY, ISSUER_CD, CARD_LAST4, PARTY_LABEL, AMOUNT, EVENT_TYPE, EVENT_AT_UTC, REVIEW_STATUS, TXN_ID FROM household.HOUSEHOLD_IMPORT ";
    private static final Set<String> TYPES = Set.of("EXPENSE","REFUND","INCOME");
    private static final Set<String> METHODS = Set.of("BANK","WALLET","CASH","CREDIT","CHECK","HIPASS");
    private static final String TOKEN_PATTERN = "[A-Za-z0-9_-]{43}";
    public HouseholdAppController(JdbcTemplate db, @Value("${household.app.google-audiences:}") String audiences) throws Exception {
        this.db = db;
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
        if (!month.matches("[1-9][0-9]{3}(0[1-9]|1[0-2])")) throw bad();
        var start=YearMonth.parse(month,DateTimeFormatter.ofPattern("uuuuMM")).atDay(1);
        var end=start.plusMonths(1);
        var entries=db.query("""
            SELECT T.TXN_ID,T.TXN_DATE,T.DESCRIPTION,T.AMOUNT,T.TXN_TYPE,T.CATEGORY_CD,P.METHOD_NAME,T.CASH_DATE,T.CASH_FLOW,T.PAYMENT_METHOD_ID,F.PAYMENT_METHOD_ID,F.METHOD_NAME
            FROM household.HOUSEHOLD_TXN T LEFT JOIN household.HOUSEHOLD_PAYMENT_METHOD P
              ON P.USER_ID=T.USER_ID AND P.PAYMENT_METHOD_ID=T.PAYMENT_METHOD_ID
            LEFT JOIN household.HOUSEHOLD_PAYMENT_METHOD F ON F.USER_ID=T.USER_ID AND F.PAYMENT_METHOD_ID=T.FROM_METHOD_ID
            WHERE T.USER_ID=? AND T.DELETED_AT IS NULL
              AND ((T.TXN_DATE>=? AND T.TXN_DATE<?) OR (T.CASH_DATE>=? AND T.CASH_DATE<?))
            ORDER BY T.TXN_DATE DESC,T.TXN_ID DESC
            """,(r,i)->new Entry(r.getString(1),r.getString(2),r.getString(3),r.getLong(4),r.getString(5),
                r.getString(6),r.getString(7),r.getString(8),r.getString(9),r.getString(10),r.getString(11),r.getString(12)),owner,start,end,start,end);
        var pending=db.query(IMPORT+" WHERE USER_ID=? AND REVIEW_STATUS='PENDING' ORDER BY IMPORT_ID DESC LIMIT 100",this::readImport,owner);
        return new Month(entries, methods(owner),pending);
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
        db.update("""
            INSERT INTO household.HOUSEHOLD_TXN
            (USER_ID,TXN_TYPE,TXN_DATE,CASH_DATE,CASH_FLOW,PAYMENT_METHOD_ID,AMOUNT,DESCRIPTION,FROM_METHOD_ID,TO_METHOD_ID,SOURCE_TYPE)
            VALUES (?,?,?,?,?,?,?,?,?,?,'MANUAL')
            """,owner,input.type(),date,date,flow,from,amount,title,internal?from:null,to);
        Long id=db.queryForObject("SELECT LAST_INSERT_ID()",Long.class);
        return new Entry(id.toString(),date.toString(),title,amount,input.type(),null,fromMethod.name(),date.toString(),flow,fromMethod.id(),internal?fromMethod.id():null,internal?fromMethod.name():null);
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
            bank==null?null:bank.toString(),card.settlementType),count);
    }

    Long activeFunding(long owner,String bank) {
        if(bank==null)return null;
        return db.queryForList("""
            SELECT PAYMENT_METHOD_ID FROM household.HOUSEHOLD_PAYMENT_METHOD
            WHERE USER_ID=? AND PAYMENT_METHOD_ID=? AND METHOD_TYPE='BANK' AND ACTIVE_YN='Y'
            """,Long.class,owner,positiveId(bank)).stream().findFirst().orElse(null);
    }

    @PostMapping("/methods") @Transactional
    public Method method(@RequestHeader(value="Authorization",required=false) String bearer,@RequestBody Method input) {
        long owner=owner(bearer);
        if (input.type==null || !METHODS.contains(input.type)) throw bad();
        String name=required(input.name,100), issuer=code(input.issuerCode), last4=last(input.last4);
        db.update("""
            INSERT INTO household.HOUSEHOLD_PAYMENT_METHOD (USER_ID,METHOD_NAME,METHOD_TYPE,SETTLEMENT_TYPE,ISSUER_CD,CARD_LAST4)
            VALUES (?,?,?,?,?,?)
            """,owner,name,input.type,isBilled(input.type)?"BILLED":"IMMEDIATE",issuer,last4);
        var id=db.queryForObject("SELECT LAST_INSERT_ID()",String.class);
        var row=new Method(id,name,input.type,issuer,last4,null,isBilled(input.type)?"BILLED":"IMMEDIATE");
        if (issuer!=null && last4!=null && matching(owner,issuer,last4).size()==1) {
            var pending=db.query(IMPORT+" WHERE USER_ID=? AND REVIEW_STATUS='PENDING' AND ISSUER_CD=? AND CARD_LAST4=? AND TXN_ID IS NULL ORDER BY IMPORT_ID LIMIT 100 FOR UPDATE",this::readImport,owner,issuer,last4);
            for(var p:pending) if(canPost(p)) post(owner,p,row);
        }
        return row;
    }
    @PostMapping("/imports") @Transactional
    public Import ingest(@RequestHeader(value="Authorization",required=false) String bearer,@RequestBody ImportInput input) {
        long owner=owner(bearer);
        if(input.sourceApp==null || !input.sourceApp.matches("[A-Za-z][A-Za-z0-9_.]{0,99}") ||
           input.eventKey==null || !input.eventKey.matches("[0-9a-f]{64}") ||
           input.type==null || !(TYPES.contains(input.type)||"TRANSFER".equals(input.type)||"UNKNOWN".equals(input.type))) throw bad();
        if(input.amount!=null && (input.amount<=0 || input.amount>999999999999999L)) throw bad();
        var day=parseDate(input.date);
        db.update("""
            INSERT INTO household.HOUSEHOLD_IMPORT
            (USER_ID,SOURCE_APP,EVENT_KEY,EVENT_TYPE,EVENT_AT_UTC,ISSUER_CD,CARD_LAST4,PARTY_LABEL,AMOUNT)
            VALUES (?,?,?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE IMPORT_ID=IMPORT_ID
            """,owner,input.sourceApp,input.eventKey,input.type,day==null?null:day.atStartOfDay(KOREA).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime(),
            code(input.issuerCode),last(input.last4),optional(input.title,200),input.amount);
        var rows=db.query(IMPORT+" WHERE USER_ID=? AND SOURCE_APP=? AND EVENT_KEY=? FOR UPDATE",this::readImport,owner,input.sourceApp,input.eventKey);
        var entry=rows.getFirst();
        if ("PENDING".equals(entry.status) && canPost(entry) && entry.issuerCode!=null && entry.last4!=null) {
            var matches=matching(owner,entry.issuerCode,entry.last4);
            if(matches.size()==1) return post(owner,entry,matches.getFirst());
        }
        return entry;
    }
    @PostMapping("/imports/{id}/resolve") @Transactional
    public Import resolve(@RequestHeader(value="Authorization",required=false) String bearer,@PathVariable long id,@RequestBody Resolve input) {
        long owner=owner(bearer);
        var rows=db.query(IMPORT+" WHERE USER_ID=? AND IMPORT_ID=? FOR UPDATE",this::readImport,owner,id);
        if(rows.isEmpty()) throw missing();
        var entry=rows.getFirst();
        if("IGNORE".equals(input.reviewedType)) {
            if(!"PENDING".equals(entry.status)) throw new ResponseStatusException(HttpStatus.CONFLICT);
            int changed=db.update("UPDATE household.HOUSEHOLD_IMPORT SET REVIEW_STATUS='IGNORED' WHERE USER_ID=? AND IMPORT_ID=? AND TXN_ID IS NULL",owner,id);
            if(changed!=1) throw new ResponseStatusException(HttpStatus.CONFLICT);
            return new Import(entry.id,entry.eventKey,entry.issuerCode,entry.last4,entry.title,entry.amount,entry.type,entry.date,"IGNORED");
        }
        if("IGNORED".equals(entry.status)) throw new ResponseStatusException(HttpStatus.CONFLICT);
        boolean ambiguous="TRANSFER".equals(entry.type)||"UNKNOWN".equals(entry.type);
        if(ambiguous && input.reviewedType==null) throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY);
        if(input.reviewedType!=null && (!ambiguous || !TYPES.contains(input.reviewedType))) throw bad();
        long methodId=positiveId(input.methodId);
        var methods=db.query(METHOD+" WHERE USER_ID=? AND PAYMENT_METHOD_ID=? AND ACTIVE_YN='Y'",this::readMethod,owner,methodId);
        if(methods.size()!=1) throw missing();
        var method=methods.getFirst();
        if(ambiguous && !Set.of("BANK","WALLET").contains(method.type)) throw bad();
        if(input.reviewedType!=null) {
            // Preserve the original notification classification in IMPORT; the linked TXN records the user's decision.
            String title=entry.title;
            if(title==null && "BANK".equals(method.type)) {
                title=switch(input.reviewedType) {
                    case "EXPENSE" -> "은행 출금";
                    case "INCOME" -> "은행 입금";
                    case "REFUND" -> "은행 환불";
                    default -> null;
                };
            }
            entry=new Import(entry.id,entry.eventKey,entry.issuerCode,entry.last4,title,entry.amount,input.reviewedType,entry.date,entry.status);
        }
        if(!canPost(entry)) throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY);
        return post(owner,entry,method);
    }

    private Import post(long owner, Import entry, Method method) {
        boolean billed="BILLED".equals(method.settlementType) && !"INCOME".equals(entry.type);
        String cash=billed?"NONE":"EXPENSE".equals(entry.type)?"OUT":"IN";
        var day=parseDate(entry.date);
        long id=Long.parseLong(entry.id), mid=Long.parseLong(method.id);
        var txn=db.query("SELECT TXN_ID FROM household.HOUSEHOLD_IMPORT WHERE USER_ID=? AND IMPORT_ID=?",
            (r,i)->Optional.ofNullable(r.getObject(1,Long.class)),owner,id).getFirst();
        if(txn.isPresent()) {
            int n=db.update("""
                UPDATE household.HOUSEHOLD_TXN SET PAYMENT_METHOD_ID=?,CASH_DATE=?,CASH_FLOW=?,TXN_TYPE=?
                WHERE USER_ID=? AND TXN_ID=? AND DELETED_AT IS NULL
                """,mid,billed?null:day,cash,entry.type,owner,txn.get());
            if(n!=1) throw new ResponseStatusException(HttpStatus.CONFLICT);
        } else {
            db.update("""
                INSERT INTO household.HOUSEHOLD_TXN (USER_ID,TXN_TYPE,TXN_DATE,CASH_DATE,CASH_FLOW,
                  PAYMENT_METHOD_ID,AMOUNT,DESCRIPTION,FROM_METHOD_ID,SOURCE_TYPE)
                VALUES (?,?,?,?,?,?,?,?,?,'MOBILE')
                """,owner,entry.type,day,billed?null:day,cash,mid,entry.amount,entry.title,!billed&&"CHECK".equals(method.type)&&!"INCOME".equals(entry.type)?activeFunding(owner,method.defaultFundingMethodId):null);
            var newId=db.queryForObject("SELECT LAST_INSERT_ID()",Long.class);
            db.update("UPDATE household.HOUSEHOLD_IMPORT SET TXN_ID=?,REVIEW_STATUS='LINKED' WHERE USER_ID=? AND IMPORT_ID=?",newId,owner,id);
        }
        return new Import(entry.id,entry.eventKey,entry.issuerCode,entry.last4,entry.title,entry.amount,entry.type,entry.date,"LINKED");
    }
    private List<Method> methods(long owner) {
        return db.query(METHOD+" WHERE USER_ID=? AND ACTIVE_YN='Y' ORDER BY DISP_ORD,PAYMENT_METHOD_ID",this::readMethod,owner);
    }
    private List<Method> matching(long owner,String issuer,String last4) {
        return db.query(METHOD+" WHERE USER_ID=? AND ACTIVE_YN='Y' AND ISSUER_CD=? AND CARD_LAST4=? LIMIT 2",this::readMethod,owner,issuer,last4);
    }
    private Method readMethod(java.sql.ResultSet r,int i) throws java.sql.SQLException {
        return new Method(r.getString(1),r.getString(2),r.getString(3),r.getString(4),r.getString(5),r.getString(6),r.getString(7));
    }
    private Import readImport(java.sql.ResultSet r,int i) throws java.sql.SQLException {
        LocalDateTime utc=r.getObject(8,LocalDateTime.class);
        return new Import(r.getString(1),r.getString(2),r.getString(3),r.getString(4),r.getString(5),
            r.getObject(6,Long.class),r.getString(7),utc==null?null:utc.atZone(ZoneOffset.UTC).withZoneSameInstant(KOREA).toLocalDate().toString(),r.getString(9));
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
    private static String hash(String s) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.US_ASCII))); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
    private static boolean isBilled(String t) { return "CREDIT".equals(t)||"HIPASS".equals(t); }
    private static boolean canPost(Import i) { return i.date!=null && i.amount!=null && i.title!=null && TYPES.contains(i.type); }
    private static String code(String s) { if(s==null||s.isBlank())return null; if(!s.matches("[A-Z0-9_]{1,30}")) throw bad(); return s; }
    private static String last(String s) { if(s==null||s.isBlank())return null; if(!s.matches("[0-9]{4}")) throw bad(); return s; }
    private static String required(String s,int max) { String value=optional(s,max); if(value==null)throw bad(); return value; }
    private static String optional(String s,int max) { if(s==null||s.isBlank())return null; s=s.strip(); if(s.length()>max||s.chars().anyMatch(Character::isISOControl))throw bad(); return s; }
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
