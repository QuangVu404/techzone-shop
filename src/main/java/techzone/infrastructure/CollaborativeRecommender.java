package techzone.infrastructure;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Component;

/** Bounded item-based weighted cosine. This component cannot add an eligible candidate. */
@Component
public class CollaborativeRecommender {
    private final DiscoveryRepository discovery;
    private final CatalogApprovalPolicy policy;
    private final ObjectMapper json;
    private final ResourceLoader resources;
    private final boolean enabled;
    private final String location,expectedSha;
    public CollaborativeRecommender(DiscoveryRepository discovery,CatalogApprovalPolicy policy,ObjectMapper json,ResourceLoader resources,
            @Value("${techzone.recommendation.collaborative.enabled:false}") boolean enabled,
            @Value("${techzone.recommendation.collaborative.demo-location:}") String location,
            @Value("${techzone.recommendation.collaborative.demo-sha256:}") String expectedSha) {
        this.discovery=discovery;this.policy=policy;this.json=json;this.resources=resources;
        this.enabled=enabled;this.location=location;this.expectedSha=expectedSha;
    }
    public boolean available(){return enabled;}
    public boolean syntheticAllowed(){return policy.syntheticDataAllowed();}
    public boolean allowed(DiscoveryRepository.Preferences p){return p.enabled() && ("LIVE".equals(p.purpose()) || syntheticAllowed());}

    public Result score(long customerId,List<Long> eligibleIds) {
        if(!enabled || customerId<=0 || eligibleIds.isEmpty())return Result.empty();
        var preference=discovery.preferences(customerId);
        if(!allowed(preference))return Result.empty();
        var history=discovery.affinities(customerId,false).getOrDefault(customerId,Map.of());
        if(history.isEmpty())return Result.empty();
        var peers="SYNTHETIC_TEST".equals(preference.purpose())?demoPeers():new ArrayList<>(discovery.affinities(customerId,true).values());
        var scores=scores(history,peers,eligibleIds);
        if(scores.isEmpty())return Result.empty();
        String fingerprint=TechZoneFixtureFeedSource.sha256((policy.indexScope()+"|"+preference.purpose()+"|"+new TreeMap<>(history)+"|"+peers).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return new Result(scores,"item-cosine-v1/"+preference.purpose()+"/"+fingerprint.substring(0,16),preference);
    }
    public boolean stillConsented(long customerId,Result result) {
        return !result.scores().isEmpty() && result.preference().equals(discovery.preferences(customerId))
                && allowed(result.preference());
    }
    /** At least three independent peers per item pair; repeated actions use a maximum weight. */
    public static Map<Long,Double> scores(Map<Long,Double> history,List<Map<Long,Double>> peers,List<Long> eligibleIds) {
        if(history.size()>100 || peers.size()>200 || peers.stream().anyMatch(p->p.size()>100) || eligibleIds.size()>1000)throw new IllegalArgumentException("Collaborative input too large");
        var result=new TreeMap<Long,Double>();
        for(long candidate:eligibleIds) {
            double sum=0;
            for(var item:history.entrySet()) {
                if(item.getKey()==candidate)continue;
                double dot=0,left=0,right=0;int support=0;
                for(var peer:peers) {
                    double a=weight(peer.get(candidate)),b=weight(peer.get(item.getKey()));
                    left+=a*a;right+=b*b;dot+=a*b;if(a>0 && b>0)support++;
                }
                if(support>=3 && left>0 && right>0)sum+=weight(item.getValue())*dot/Math.sqrt(left*right);
            }
            if(sum>0 && Double.isFinite(sum))result.put(candidate,sum);
        }
        return Map.copyOf(result);
    }
    private static double weight(Double value) {
        if(value==null)return 0;
        if(!Double.isFinite(value) || value<0 || value>5)throw new IllegalArgumentException("Invalid affinity weight");
        return value;
    }
    private List<Map<Long,Double>> demoPeers() {
        if(!syntheticAllowed() || (!location.startsWith("file:") && !location.startsWith("classpath:")) || !expectedSha.matches("[a-f0-9]{64}"))
            throw new IllegalStateException("DEMO cohort not configured for this environment");
        try(var input=resources.getResource(location).getInputStream()) {
            byte[] bytes=input.readNBytes(1_048_577);
            if(bytes.length>1_048_576 || !expectedSha.equals(TechZoneFixtureFeedSource.sha256(bytes)))throw new IllegalStateException("Cohort hash mismatch");
            var data=json.readTree(bytes);
            if(data.path("schemaVersion").asInt()!=1 || !"TECHZONE_CF_DEMO_V1".equals(data.path("sourceKey").asText())
                    || !"SYNTHETIC_TEST".equals(data.path("purpose").asText()) || !data.path("profiles").isArray()
                    || data.path("profiles").size()>200)throw new IllegalStateException("Invalid cohort scope");
            var skuSet=new TreeSet<String>();var actors=new HashSet<String>();
            for(var profile:data.path("profiles")) {
                if(profile.path("id").asText().isBlank() || !actors.add(profile.path("id").asText()) || !profile.path("items").isArray() || profile.path("items").size()>100)
                    throw new IllegalStateException("Invalid cohort actor");
                for(var item:profile.path("items"))skuSet.add(item.path("sku").asText());
            }
            var ids=discovery.variantIdsBySku(List.copyOf(skuSet));
            if(ids.size()!=skuSet.size())throw new IllegalStateException("Cohort catalog binding changed");
            List<Map<Long,Double>> peers=new ArrayList<>();
            for(var profile:data.path("profiles")) {
                Map<Long,Double> items=new TreeMap<>();
                for(var item:profile.path("items")) {
                    double w=item.path("weight").asDouble(-1);weight(w);
                    Long id=ids.get(item.path("sku").asText());
                    if(items.putIfAbsent(id,w)!=null)throw new IllegalStateException("Duplicate cohort item");
                }
                peers.add(items);
            }
            return List.copyOf(peers);
        } catch(java.io.IOException failure){throw new IllegalStateException("DEMO cohort unavailable",failure);}
    }
    public record Result(Map<Long,Double> scores,String version,DiscoveryRepository.Preferences preference) {
        public static Result empty(){return new Result(Map.of(),null,null);}
    }
    public static List<Long> fuse(List<Long> base,Map<Long,Double> scores,boolean withE5) {
        if(!new HashSet<>(base).containsAll(scores.keySet()))throw new IllegalStateException("Collaborative output escaped eligible set");
        if(scores.values().stream().anyMatch(v->v==null || v<=0 || !Double.isFinite(v)))throw new IllegalStateException("Invalid collaborative score");
        var positive=scores.entrySet().stream().filter(e->e.getValue()>0 && Double.isFinite(e.getValue()))
            .sorted(Map.Entry.<Long,Double>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey())).map(Map.Entry::getKey).toList();
        if(positive.isEmpty())return base;
        Map<Long,Double> fused=new HashMap<>();
        if(withE5)for(int i=0;i<base.size();i++)fused.put(base.get(i),1.0/(61+i));
        for(int i=0;i<positive.size();i++)fused.merge(positive.get(i),1.0/(61+i),Double::sum);
        return base.stream().sorted(Comparator.<Long>comparingDouble(id->fused.getOrDefault(id,0.0)).reversed().thenComparingLong(Long::longValue)).toList();
    }
}
