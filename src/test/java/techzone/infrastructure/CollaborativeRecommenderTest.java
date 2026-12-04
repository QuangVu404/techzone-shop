package techzone.infrastructure;

import static org.assertj.core.api.Assertions.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class CollaborativeRecommenderTest {
    @Test void weightedCosineUsesIndependentPeersAndNeverScoresSelfOrAddsCandidates() {
        var peers=List.of(Map.of(10L,3.0,20L,5.0),Map.of(10L,3.0,20L,5.0),Map.of(10L,3.0,20L,5.0));
        var result=CollaborativeRecommender.scores(Map.of(10L,3.0),peers,List.of(10L,20L,30L));
        assertThat(result).containsOnly(entry(20L,3.0));
        assertThat(CollaborativeRecommender.scores(Map.of(10L,3.0),peers.subList(0,2),List.of(20L))).isEmpty();
        assertThat(CollaborativeRecommender.scores(Map.of(),peers,List.of(20L))).isEmpty();
    }
    @Test void fusionPromotesSupportedCandidateButKeepsCompleteEligibleSetAndStableTies() {
        assertThat(CollaborativeRecommender.fuse(List.of(30L,20L,10L),Map.of(10L,2.0),true)).containsExactly(10L,30L,20L);
        assertThat(CollaborativeRecommender.fuse(List.of(30L,20L,10L),Map.of(10L,2.0),false)).containsExactly(10L,20L,30L);
        assertThatThrownBy(()->CollaborativeRecommender.fuse(List.of(10L),Map.of(99L,1.0),true)).isInstanceOf(IllegalStateException.class);
    }
    @Test void invalidWeightsAndOversizedInputsFailClosed() {
        assertThatThrownBy(()->CollaborativeRecommender.scores(Map.of(10L,1.0),List.of(Map.of(20L,Double.NaN)),List.of(20L))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->CollaborativeRecommender.scores(Map.of(10L,1.0),Collections.nCopies(201,Map.of()),List.of(20L))).isInstanceOf(IllegalArgumentException.class);
    }
}
