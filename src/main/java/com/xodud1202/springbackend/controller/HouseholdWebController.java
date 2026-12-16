package com.xodud1202.springbackend.controller;

import com.xodud1202.springbackend.domain.work.household.HouseholdEntryRequest;
import com.xodud1202.springbackend.mapper.CommonMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/** The browser uses the same authenticated household owner and storage as Android. */
@RestController
@RequestMapping("/api/household-app/web")
@ConditionalOnProperty(name="household.app.enabled", havingValue="true")
public class HouseholdWebController {
    private static final String AUTH="Authorization";
    private static final String MONTH="[1-9][0-9]{3}(0[1-9]|1[0-2])";
    private static final DateTimeFormatter BILL=DateTimeFormatter.ofPattern("uuuuMM",Locale.ROOT);
    private static final ZoneId SEOUL=ZoneId.of("Asia/Seoul");
    private static final Set<String> METHODS=Set.of("CREDIT","CHECK","HIPASS","CASH","BANK","WALLET","LEGACY_TRANSFER");
    private static final Set<String> TYPES=Set.of("EXPENSE","REFUND","INCOME","CARD_PAYMENT","TRANSFER");
    private static final Set<String> ACCOUNT_TYPES=Set.of("BANK","WALLET","CASH");
    private static final String METHOD_SQL="""
        SELECT PAYMENT_METHOD_ID,METHOD_NAME,METHOD_TYPE,PAYMENT_DAY,BILL_CUTOFF_DAY,
               CUTOFF_MONTHS_BEFORE,ACTIVE_YN,DISP_ORD,DEFAULT_FUNDING_METHOD_ID,ISSUER_CD,CARD_LAST4
        FROM household.HOUSEHOLD_PAYMENT_METHOD WHERE USER_ID=?
        """;
    private static final String ENTRY_SQL="""
        SELECT T.TXN_ID,T.PAYMENT_METHOD_ID,T.TXN_TYPE,T.TXN_DATE,T.DESCRIPTION,T.AMOUNT,
               T.BILL_MONTH,T.CATEGORY_CD,T.BUSINESS_YN,T.MEMO,T.CASH_DATE,T.CASH_FLOW,T.BILL_SOURCE,T.FROM_METHOD_ID,T.FUNDING_CLEARED_YN,T.TO_METHOD_ID
        FROM household.HOUSEHOLD_TXN T WHERE T.USER_ID=? AND T.DELETED_AT IS NULL
        """;
    public record Entry(long id,long methodId,String type,LocalDate date,String description,long amount,
        String billMonth,String categoryCode,String businessYn,String memo,LocalDate cashDate,String cashFlow,String billSource,Long fromMethodId,@com.fasterxml.jackson.annotation.JsonIgnore String fundingClearedYn,Long toMethodId) {}
    public record WebEntryRequest(Long methodId,String type,LocalDate date,String description,Long amount,String billMonth,String categoryCode,boolean business,String memo,Long fromMethodId,Boolean useDefaultFunding,Long toMethodId,LocalDate cashDate) {}
    public record WebMethod(long id,String name,String type,Integer paymentDay,Integer cutoffDay,Integer monthsBefore,
                            String activeYn,Integer displayOrder,Long defaultFundingMethodId,String issuerCode,String last4) {
        boolean hasBillingCycle(){return paymentDay!=null&&cutoffDay!=null&&monthsBefore!=null;}
    }
    public record Ledger(String month,List<WebMethod> methods,List<Entry> entries,Map<String,String> categories,List<HouseholdAppController.Import> pending) {}
    public record WebMethodRequest(String name,String type,Integer paymentDay,Integer cutoffDay,Integer monthsBefore,Integer displayOrder,String issuerCode,String last4) {}
    private final HouseholdAppController auth;
    private final JdbcTemplate db;
    private final CommonMapper commonMapper;

    public HouseholdWebController(HouseholdAppController auth,JdbcTemplate db,CommonMapper commonMapper){
        this.auth=auth;this.db=db;this.commonMapper=commonMapper;
    }

    @GetMapping @Transactional(readOnly=true)
    public Ledger month(@RequestHeader(value=AUTH,required=false) String bearer,@RequestParam String month){
        long owner=auth.owner(bearer);
        if(!month.matches(MONTH)||month.equals("999912")) throw bad("조회 월을 확인해 주세요.");
        LocalDate start=YearMonth.parse(month,BILL).atDay(1),end=start.plusMonths(1);
        var methods=db.query(METHOD_SQL+" ORDER BY DISP_ORD,PAYMENT_METHOD_ID",this::method,owner);
        var entries=db.query(ENTRY_SQL+"""
            AND T.TXN_TYPE IN ('EXPENSE','REFUND','INCOME','CARD_PAYMENT','TRANSFER')
            AND ((T.TXN_DATE>=? AND T.TXN_DATE<?) OR (T.CASH_DATE>=? AND T.CASH_DATE<?)
                 OR T.BILL_MONTH=? OR (T.TXN_TYPE IN ('EXPENSE','REFUND') AND EXISTS (
                     SELECT 1 FROM household.HOUSEHOLD_TXN P
                     WHERE P.USER_ID=T.USER_ID AND P.PAYMENT_METHOD_ID=T.PAYMENT_METHOD_ID
                       AND P.BILL_MONTH=T.BILL_MONTH AND P.TXN_TYPE='CARD_PAYMENT' AND P.DELETED_AT IS NULL
                       AND P.CASH_FLOW='OUT' AND P.CASH_DATE>=? AND P.CASH_DATE<?)))
            ORDER BY T.TXN_DATE DESC,T.TXN_ID DESC
            """,this::entry,owner,start,end,start,end,month,start,end);
        return new Ledger(month,methods,entries,categories(),auth.pending(owner));
    }

    @PatchMapping("/methods/{id}/default-funding") @Transactional
    public WebDefaultFundingResult setDefaultFunding(@RequestHeader(value=AUTH,required=false) String bearer,
                  @PathVariable long id,@RequestBody HouseholdAppController.DefaultFunding input) {
        var result=auth.setDefaultFunding(bearer,Long.toString(id),input);
        return new WebDefaultFundingResult(methodForUpdate(auth.owner(bearer),id),result.updatedCount());
    }
    public record WebDefaultFundingResult(WebMethod method,int updatedCount) {}

    @PostMapping("/methods") @ResponseStatus(HttpStatus.CREATED) @Transactional
    public void createMethod(@RequestHeader(value=AUTH,required=false) String bearer,@RequestBody WebMethodRequest input){
        writeMethod(auth.owner(bearer),null,input);
    }
    @PutMapping("/methods/{id}") @ResponseStatus(HttpStatus.NO_CONTENT) @Transactional
    public void editMethod(@RequestHeader(value=AUTH,required=false) String bearer,@PathVariable long id,@RequestBody WebMethodRequest input){
        writeMethod(auth.owner(bearer),id,input);
    }
    private void writeMethod(long owner,Long id,WebMethodRequest input){
        String type=Objects.equals(input.type(),"TRANSFER")?"LEGACY_TRANSFER":input.type();
        if(type==null || !METHODS.contains(type)) throw bad("결제수단 종류를 확인해 주세요.");
        String name=required(input.name(),100);
        boolean billed=input.paymentDay()!=null || input.cutoffDay()!=null || input.monthsBefore()!=null;
        if(billed && (!day(input.paymentDay())||!day(input.cutoffDay())||input.monthsBefore()==null
              ||input.monthsBefore()<0||input.monthsBefore()>1||!Set.of("CREDIT","CHECK","HIPASS").contains(type))
            ||input.displayOrder()!=null&&input.displayOrder()<0)
            throw bad("결제일, 마감일 및 표시 순서를 확인해 주세요.");
        String settlement=billed||Set.of("CREDIT","HIPASS").contains(type)?"BILLED":"IMMEDIATE";
        String issuer=HouseholdAppController.code(input.issuerCode());
        String suffix=HouseholdAppController.maskedSuffix(input.last4(),"BANK".equals(type)||"WALLET".equals(type));
        if(id==null){
            db.update("""
                INSERT INTO household.HOUSEHOLD_PAYMENT_METHOD
                    (USER_ID,METHOD_NAME,METHOD_TYPE,SETTLEMENT_TYPE,PAYMENT_DAY,BILL_CUTOFF_DAY,CUTOFF_MONTHS_BEFORE,DISP_ORD,ISSUER_CD,CARD_LAST4)
                VALUES (?,?,?,?,?,?,?,?,?,?)
                """,owner,name,type,settlement,input.paymentDay(),input.cutoffDay(),input.monthsBefore(),
                input.displayOrder()==null?0:input.displayOrder(),issuer,suffix);
        }else{
            var existing=methodForUpdate(owner,id);
            if(!existing.type().equals(type))throw bad("기존 결제수단 종류는 바꿀 수 없습니다.");
            if(input.issuerCode()==null) issuer=existing.issuerCode();
            if(input.last4()==null) suffix=existing.last4();
            db.update("""
                UPDATE household.HOUSEHOLD_PAYMENT_METHOD SET METHOD_NAME=?,SETTLEMENT_TYPE=?,PAYMENT_DAY=?,
                    BILL_CUTOFF_DAY=?,CUTOFF_MONTHS_BEFORE=?,DISP_ORD=COALESCE(?,DISP_ORD),ISSUER_CD=?,CARD_LAST4=?
                WHERE USER_ID=? AND PAYMENT_METHOD_ID=?
                """,name,settlement,input.paymentDay(),input.cutoffDay(),input.monthsBefore(),input.displayOrder(),issuer,suffix,owner,id);
            if(!Objects.equals(existing.issuerCode(),issuer)||!Objects.equals(existing.last4(),suffix))auth.clearMethodRules(owner,id);
        }
    }
    @PostMapping("/entries") @ResponseStatus(HttpStatus.CREATED) @Transactional
    public void createEntry(@RequestHeader(value=AUTH,required=false) String bearer,@RequestBody WebEntryRequest input){
        writeEntry(auth.owner(bearer),null,input);
    }
    @PutMapping("/entries/{id}") @ResponseStatus(HttpStatus.NO_CONTENT) @Transactional
    public void editEntry(@RequestHeader(value=AUTH,required=false) String bearer,@PathVariable long id,@RequestBody WebEntryRequest input){
        long owner=auth.owner(bearer);
        var previous=db.query(ENTRY_SQL+" AND T.TXN_ID=? FOR UPDATE",this::entry,owner,id)
                .stream().findFirst().orElseThrow(HouseholdWebController::missing);
        if(!TYPES.contains(previous.type())) throw bad("웹에서 수정할 수 없는 거래 유형입니다.");
        writeEntry(owner,previous,input);
    }
    @DeleteMapping("/entries/{id}") @ResponseStatus(HttpStatus.NO_CONTENT) @Transactional
    public void deleteEntry(@RequestHeader(value=AUTH,required=false) String bearer,@PathVariable long id){
        long owner=auth.owner(bearer);
        if(db.update("""
            UPDATE household.HOUSEHOLD_TXN SET DELETED_AT=UTC_TIMESTAMP()
            WHERE USER_ID=? AND TXN_ID=? AND DELETED_AT IS NULL
              AND TXN_TYPE IN ('EXPENSE','REFUND','INCOME','CARD_PAYMENT','TRANSFER')
            """,owner,id)!=1)throw missing();
    }
    private void writeEntry(long owner,Entry previous,WebEntryRequest input){
        String type=input.type(); LocalDate date=input.date(); Long amount=input.amount();
        if(type==null||!TYPES.contains(type)||date==null||date.getYear()<1000||date.isAfter(LocalDate.now(SEOUL))
           ||amount==null||amount<1||amount>999999999999999L||input.methodId()==null
           ||input.memo()!=null&&input.memo().length()>500)
            throw bad("결제수단, 날짜 및 금액을 확인해 주세요.");
        String desc=required(input.description(),200);
        var method=methodForUpdate(owner,input.methodId());
        boolean sameMethod=previous!=null&&previous.methodId()==method.id();
        if(!sameMethod&&!"Y".equals(method.activeYn())) throw bad("사용할 수 없는 결제수단입니다.");
        boolean transfer=type.equals("TRANSFER");
        Long destination=input.toMethodId();
        if(transfer){
            if(destination==null||destination==method.id()||!ACCOUNT_TYPES.contains(method.type())||input.fromMethodId()!=null)throw bad("보내는 수단과 받는 수단을 확인해 주세요.");
            var target=methodForUpdate(owner,destination);
            if(!"Y".equals(target.activeYn())||!ACCOUNT_TYPES.contains(target.type()))throw bad("받는 수단을 확인해 주세요.");
        }else if(destination!=null)throw bad("이체에서만 받는 수단을 지정할 수 있습니다.");
        boolean purchase=type.equals("EXPENSE")||type.equals("REFUND");
        boolean billedPurchase=purchase&&(method.hasBillingCycle()||Set.of("CREDIT","HIPASS").contains(method.type()));
        boolean previousPurchase=previous!=null&&(previous.type().equals("EXPENSE")||previous.type().equals("REFUND"));
        boolean samePurchase=sameMethod&&purchase&&previousPurchase&&date.equals(previous.date());
        boolean sameCash=sameMethod&&date.equals(previous.date())&&type.equals(previous.type());
        String category=purchase&&input.categoryCode()!=null&&!input.categoryCode().isBlank()?input.categoryCode().strip():null;
        if(category!=null&&(category.length()>30||
           ((previous==null||!category.equals(previous.categoryCode()))&&!categories().containsKey(category))))
            throw bad("사용할 수 없는 카테고리입니다.");
        String billMonth=null,billSource=null;
        if(type.equals("CARD_PAYMENT")){
            billMonth=input.billMonth();billSource="MANUAL";
            if(billMonth==null||!billMonth.matches(MONTH)
              ||(!method.hasBillingCycle()&&!Set.of("CREDIT","HIPASS").contains(method.type())&&!(sameMethod&&previous.type().equals(type)&&Objects.equals(previous.billMonth(),billMonth))))
                throw bad("납부 대상 카드와 청구월을 확인해 주세요.");
        }else if(samePurchase){
            billMonth=previous.billMonth();billSource=previous.billSource();
        }else if(purchase&&method.hasBillingCycle()){
            YearMonth month=YearMonth.from(date);
            if(date.getDayOfMonth()>Math.min(method.cutoffDay(),month.lengthOfMonth()))month=month.plusMonths(1);
            billMonth=month.plusMonths(method.monthsBefore()).format(BILL);
            if(!billMonth.matches(MONTH)) throw bad("청구월을 확인해 주세요.");
            billSource="AUTO";
        }
        LocalDate cashDate=billedPurchase?null:date;
        String cashFlow=transfer?"INTERNAL":cashDate==null?"NONE":type.equals("INCOME")||type.equals("REFUND")?"IN":"OUT";
        if(sameCash&&!transfer){cashDate=previous.cashDate();cashFlow=previous.cashFlow();}
        if(input.cashDate()!=null&&!transfer){
            if(input.cashDate().getYear()<1000||input.cashDate().isAfter(LocalDate.now(SEOUL))
                ||billedPurchase&&(!sameCash||!Objects.equals(previous.cashDate(),input.cashDate())))
                throw bad("실제 입출금 날짜를 확인해 주세요.");
            cashDate=input.cashDate();cashFlow=type.equals("INCOME")||type.equals("REFUND")?"IN":"OUT";
        }
        String business=purchase&&input.business()?"Y":"N";
        boolean eligible=type.equals("CARD_PAYMENT")||(purchase&&"CHECK".equals(method.type())&&cashDate!=null);
        Long funding=transfer?method.id():null;
        String cleared="N";
        if(eligible){
            if(Boolean.TRUE.equals(input.useDefaultFunding())||(previous==null&&input.useDefaultFunding()==null&&input.fromMethodId()==null)){
                var configured=method.defaultFundingMethodId();
                funding=auth.activeFunding(owner,configured==null?null:configured.toString());
            } else if(input.fromMethodId()!=null){
                funding=auth.activeFunding(owner,input.fromMethodId().toString());
                if(funding==null && !(previous!=null&&sameMethod&&Objects.equals(previous.fromMethodId(),input.fromMethodId())))
                    throw bad("Select an active bank account.");
                if(funding==null)funding=previous.fromMethodId();
            } else if(Boolean.FALSE.equals(input.useDefaultFunding())){
                cleared="Y";
            } else if(sameMethod&&previous!=null){
                funding=previous.fromMethodId();
                cleared=previous.fundingClearedYn();
            }
        }
        if(type.equals("CARD_PAYMENT")&&funding==null&&previous==null)throw bad("선택한 카드의 출금계좌를 확인해 주세요.");
        if(previous==null){
            db.update("""
                INSERT INTO household.HOUSEHOLD_TXN (USER_ID,PAYMENT_METHOD_ID,TXN_TYPE,TXN_DATE,DESCRIPTION,
                    AMOUNT,BILL_MONTH,BILL_SOURCE,CATEGORY_CD,BUSINESS_YN,MEMO,CASH_DATE,CASH_FLOW,FROM_METHOD_ID,FUNDING_CLEARED_YN,TO_METHOD_ID,SOURCE_TYPE)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,'MANUAL')
                """,owner,method.id(),type,date,desc,amount,billMonth,billSource,category,business,input.memo(),cashDate,cashFlow,funding,cleared,destination);
        } else {
            int changed=db.update("""
                UPDATE household.HOUSEHOLD_TXN SET PAYMENT_METHOD_ID=?,TXN_TYPE=?,TXN_DATE=?,DESCRIPTION=?,
                    AMOUNT=?,BILL_MONTH=?,BILL_SOURCE=?,CATEGORY_CD=?,BUSINESS_YN=?,MEMO=?,CASH_DATE=?,CASH_FLOW=?,FROM_METHOD_ID=?,FUNDING_CLEARED_YN=?,TO_METHOD_ID=?
                WHERE USER_ID=? AND TXN_ID=? AND DELETED_AT IS NULL
                """,method.id(),type,date,desc,amount,billMonth,billSource,category,business,input.memo(),
                cashDate,cashFlow,funding,cleared,destination,owner,previous.id());
            if(changed!=1)throw missing();
        }
    }
    private WebMethod methodForUpdate(long owner,long id){
        return db.query(METHOD_SQL+" AND PAYMENT_METHOD_ID=? FOR UPDATE",this::method,owner,id)
                 .stream().findFirst().orElseThrow(HouseholdWebController::missing);
    }
    private WebMethod method(ResultSet r,int row)throws SQLException{
        return new WebMethod(r.getLong(1),r.getString(2),r.getString(3),r.getObject(4,Integer.class),
                r.getObject(5,Integer.class),r.getObject(6,Integer.class),r.getString(7),r.getObject(8,Integer.class),r.getObject(9,Long.class),r.getString(10),r.getString(11)==null?null:r.getString(11).strip());
    }
    private Entry entry(ResultSet r,int row)throws SQLException{
        return new Entry(r.getLong(1),r.getLong(2),r.getString(3),r.getObject(4,LocalDate.class),r.getString(5),
                r.getLong(6),r.getString(7),r.getString(8),r.getString(9),r.getString(10),r.getObject(11,LocalDate.class),
                r.getString(12),r.getString(13),r.getObject(14,Long.class),r.getString(15),r.getObject(16,Long.class));
    }
    private Map<String,String> categories(){
        Map<String,String> categories=new LinkedHashMap<>();
        commonMapper.getCommonCodeList("CARD_EXP_CAT").forEach(c->categories.put(c.getCd(),c.getCdNm()));
        return categories;
    }
    private static String required(String value,int max){
        if(value==null||value.isBlank()||value.strip().length()>max)throw bad("이름 또는 제목을 확인해 주세요.");
        return value.strip();
    }
    private static boolean day(Integer value){return value!=null&&value>=1&&value<=31;}
    private static ResponseStatusException bad(String message){return new ResponseStatusException(HttpStatus.BAD_REQUEST,message);}
    private static ResponseStatusException missing(){return new ResponseStatusException(HttpStatus.NOT_FOUND);}
}
