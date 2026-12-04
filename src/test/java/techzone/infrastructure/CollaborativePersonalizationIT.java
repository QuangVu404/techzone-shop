package techzone.infrastructure;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.techzone.bootstrap.TechZoneApplication;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(classes=TechZoneApplication.class,properties="techzone.recommendation.collaborative.enabled=true")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CollaborativePersonalizationIT {
    @Autowired DiscoveryRepository discovery;
    @Autowired CollaborativeRecommender collaborative;
    @Autowired TechZoneDatabase database;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;
    final List<Long> customers=new ArrayList<>();
    long customer() {
        long id=database.nextId();customers.add(id);
        jdbc.update("insert into app_user(user_id,created_at,updated_at) values(?,timezone('UTC',now()),timezone('UTC',now()))",id);
        jdbc.update("insert into customer values(?)",id);
        jdbc.update("insert into user_account values(?,?,'ACTIVE')",id,"cf-it-"+id);
        jdbc.update("insert into user_account_role values(?,'CUSTOMER')",id);
        return id;
    }
    String subject(long id){return "cf-it-"+id;}
    @AfterEach void cleanup() {
        for(long id:customers) {
            jdbc.update("delete from recommendation_list where customer_id=?",id);
            jdbc.update("delete from order_item where order_id in(select order_id from sales_order where customer_id=?)",id);
            jdbc.update("delete from sales_order where customer_id=?",id);
            jdbc.update("delete from interaction_event where customer_id=?",id);
            jdbc.update("delete from personalization_profile where customer_id=?",id);
            jdbc.update("delete from cart_item where cart_id in(select cart_id from shopping_cart where customer_id=?)",id);
            jdbc.update("delete from shopping_cart where customer_id=?",id);
            jdbc.update("delete from user_account_role where user_id=?",id);
            jdbc.update("delete from user_account where user_id=?",id);
            jdbc.update("delete from customer where customer_id=?",id);
            jdbc.update("delete from app_user where user_id=?",id);
        }
    }
    @Test void optInDedupeCooldownRevokeAndPrincipalOwnership() throws Exception {
        long id=customer(),other=customer();UUID key=UUID.randomUUID();
        assertThat(discovery.recordInteraction(id,3001,"VIEW","LIVE_UI",key,false)).isFalse();
        mvc.perform(put("/api/personalization/preferences").header("X-TechZone-Test-Subject",subject(id)).contentType("application/json").content("{\"enabled\":true}")).andExpect(status().isOk()).andExpect(jsonPath("$.enabled").value(true));
        assertThat(discovery.recordInteraction(id,3001,"VIEW","LIVE_UI",key,false)).isTrue();
        assertThat(discovery.recordInteraction(id,3001,"VIEW","LIVE_UI",key,false)).isFalse();
        assertThat(discovery.recordInteraction(id,3001,"VIEW","LIVE_UI",UUID.randomUUID(),false)).isFalse();
        assertThatThrownBy(()->discovery.recordInteraction(id,3004,"VIEW","LIVE_UI",key,false)).isInstanceOf(IllegalArgumentException.class);
        assertThat(discovery.preferences(other).enabled()).isFalse();
        mvc.perform(post("/api/personalization/views").contentType("application/json").content("{\"variantId\":3001,\"eventKey\":\""+UUID.randomUUID()+"\"}")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/products/variants/3001/recommendations?context=personalized")).andExpect(status().isForbidden());
        discovery.updatePreferences(id,false);
        assertThat(discovery.findRecentEvents(id,10)).isEmpty();
        assertThat(discovery.affinities(id,false)).isEmpty();
        discovery.updatePreferences(id,true);
        assertThat(discovery.affinities(id,false)).isEmpty();
    }
    @Test void livePeersNeedConsentActiveStatusAndThreeSupportersAndNeverUseSyntheticFixtures() {
        long target=customer();discovery.updatePreferences(target,true);
        discovery.recordInteraction(target,3001,"ADD_TO_CART","CART_SUCCESS",UUID.randomUUID(),false);
        List<Long> peers=new ArrayList<>();
        for(int i=0;i<3;i++) {
            long peer=customer();peers.add(peer);discovery.updatePreferences(peer,true);
            discovery.recordInteraction(peer,3001,"ADD_TO_CART","CART_SUCCESS",UUID.randomUUID(),false);
            discovery.recordInteraction(peer,3004,"ADD_TO_CART","CART_SUCCESS",UUID.randomUUID(),false);
        }
        var result=collaborative.score(target,List.of(3004L));assertThat(result.scores()).containsKey(3004L);
        assertThat(result.version()).contains("/LIVE/");assertThat(collaborative.stillConsented(target,result)).isTrue();
        jdbc.update("update user_account set account_status='SUSPENDED' where user_id=?",peers.getFirst());
        assertThat(collaborative.score(target,List.of(3004L)).scores()).isEmpty();
        jdbc.update("update user_account set account_status='ACTIVE' where user_id=?",peers.getFirst());
        jdbc.update("update personalization_profile set purpose='SYNTHETIC_TEST' where customer_id=?",peers.getFirst());
        assertThat(collaborative.score(target,List.of(3004L)).scores()).isEmpty();
        discovery.updatePreferences(target,false);assertThat(collaborative.stillConsented(target,result)).isFalse();
    }
    @Test void cartRecordsOnlySuccessfulCommitAndDisabledProfilesStayCold() throws Exception {
        long id=customer();discovery.updatePreferences(id,true);
        mvc.perform(post("/api/cart/items").header("X-TechZone-Test-Subject",subject(id)).contentType("application/json").content("{\"variantId\":3004,\"quantity\":1}")).andExpect(status().isOk());
        assertThat(discovery.findRecentEvents(id,10)).singleElement().satisfies(e->assertThat(e.getEventSource()).isEqualTo("CART_SUCCESS"));
        mvc.perform(post("/api/cart/items").header("X-TechZone-Test-Subject",subject(id)).contentType("application/json").content("{\"variantId\":3004,\"quantity\":999999}")).andExpect(status().isConflict());
        assertThat(discovery.findRecentEvents(id,10)).hasSize(1);
        mvc.perform(get("/api/products/variants/3001/recommendations?context=personalized").header("X-TechZone-Test-Subject",subject(id))).andExpect(status().isOk()).andExpect(jsonPath("$.personalized").value(false));
    }
    @Test void purchaseSignalsRequireConfirmedOrdersAfterConsentAndWithinNinetyDays() {
        long id=customer();discovery.updatePreferences(id,true);
        long cart=database.nextId(),order=database.nextId();
        jdbc.update("insert into shopping_cart(cart_id,customer_id,cart_status,created_at,updated_at) values(?,?,'OPEN',timezone('UTC',now()),timezone('UTC',now()))",cart,id);
        jdbc.update("insert into sales_order values(?,?,?,?,'PENDING_PAYMENT',100,0,timezone('UTC',clock_timestamp()),?,'cf-test','CARD')",order,"CF-"+order,id,cart,"CF-"+order);
        jdbc.update("insert into order_item values(?,?,3004,1,100,0,100)",database.nextId(),order);
        assertThat(discovery.affinities(id,false)).isEmpty();
        jdbc.update("update sales_order set order_status='CONFIRMED' where order_id=?",order);
        assertThat(discovery.affinities(id,false).get(id)).containsEntry(3004L,5.0);
        jdbc.update("update personalization_profile set consented_at=timezone('UTC',clock_timestamp())+interval '1 minute' where customer_id=?",id);
        assertThat(discovery.affinities(id,false)).isEmpty();
        jdbc.update("update personalization_profile set consented_at=timezone('UTC',clock_timestamp())-interval '1 year' where customer_id=?",id);
        jdbc.update("update sales_order set created_at=timezone('UTC',now())-interval '91 days' where order_id=?",order);
        assertThat(discovery.affinities(id,false)).isEmpty();
    }
}
