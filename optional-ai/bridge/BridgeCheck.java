import io.github.balus13.cacheoncue.ai.*;
import java.time.*;
import java.util.*;
class BridgeCheck {
 public static void main(String[] args){
    var h=new AiStrategy.History(12,12,12,YearMonth.of(2026,2),ZoneOffset.UTC,1500,false,.5);
    var gate=new ShadowGate(100);
    var at=Instant.parse("2026-02-01T00:00:00Z");
    for(var mode:Forecast.Mode.values()){
        var s=new AiStrategy<String>(mode,x->.8,(k,r,t)->List.of(),gate,d->{});
        var jobs=s.plan("key",h,at);
        assert jobs.size()==(mode==Forecast.Mode.AI?1:0);
        if(!jobs.isEmpty())assert jobs.get(0).getDue().equals(Instant.parse("2026-02-11T01:00:00Z"));
        assert s.plan("key",h,at.plusSeconds(20*86400)).isEmpty();
    }
    System.out.println("PASS RC92 bridge");
 }
}
