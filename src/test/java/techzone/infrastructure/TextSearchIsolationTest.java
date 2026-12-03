package techzone.infrastructure;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.*;

class TextSearchIsolationTest {
    @Configuration static class ConsumerConfiguration {
        @Bean Optional<VectorIndex> recommendationConsumer(Optional<VectorIndex> candidate) {return candidate;}
    }
    @Test void uc01IndexDoesNotImplicitlyEnableUc12Ranking() {
        try(var context=new AnnotationConfigApplicationContext()) {
            context.registerBean(TextEmbeddingClient.class,()->mock(TextEmbeddingClient.class));
            context.registerBean(SemanticCatalogSnapshot.class,()->mock(SemanticCatalogSnapshot.class));
            context.registerBean(ObjectMapper.class,()->new ObjectMapper());
            context.register(TextSearchConfiguration.class,ConsumerConfiguration.class);context.refresh();
            assertThat(context.getBean("uc01TextIndex")).isInstanceOf(VectorIndex.class);
            assertThat((Optional<?>)context.getBean("recommendationConsumer")).isEmpty();
        }
    }
}
