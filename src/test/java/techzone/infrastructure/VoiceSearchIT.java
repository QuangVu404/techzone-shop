package techzone.infrastructure;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.techzone.bootstrap.TechZoneApplication;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@SpringBootTest(classes=TechZoneApplication.class,properties={"techzone.voice.enabled=true","techzone.voice.temp-dir=out/voice-it-temp","techzone.search.semantic.enabled=true"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class VoiceSearchIT {
    @MockitoBean SpeechRecognizer recognizer;
    @MockitoBean(name="uc01TextIndex") LocalTextVectorIndex vector;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    MockMultipartFile audio() {return new MockMultipartFile("audio","../../not-used.exe","application/x-executable","RIFF0000WAVEdata".getBytes());}
    SpeechRecognizer.Transcription text(String text) {return new SpeechRecognizer.Transcription(text,"vi",3,LocalWhisperRecognizer.MODEL,LocalWhisperRecognizer.REVISION,"b".repeat(64),LocalWhisperRecognizer.RECIPE);}
    String route="/api/products/search/voice/transcriptions";
    void empty() throws Exception {try(var files=Files.list(Path.of("out/voice-it-temp"))) {assertThat(files).isEmpty();}}

    @Test void anonymousPostReturnsEditableTranscriptWithoutRetrievalOrBusinessWrites() throws Exception {
        long orders=jdbc.queryForObject("select count(*) from sales_order",Long.class);
        when(recognizer.transcribe(any())).thenAnswer(call->{assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();return text("máy tính cho công việc");});
        mvc.perform(multipart(route).file(audio())).andExpect(status().isOk()).andExpect(jsonPath("$.transcription.transcript").value("máy tính cho công việc"))
                .andExpect(jsonPath("$.requiresConfirmation").value(true)).andExpect(jsonPath("$.maxQueryChars").value(255));
        verifyNoInteractions(vector);assertThat(jdbc.queryForObject("select count(*) from sales_order",Long.class)).isEqualTo(orders);empty();
    }
    @Test void missingEmptyAndDisguisedInputAreRecoverable() throws Exception {
        mvc.perform(multipart(route)).andExpect(status().isBadRequest());
        mvc.perform(multipart(route).file(new MockMultipartFile("audio",new byte[0]))).andExpect(status().isUnprocessableEntity());
        mvc.perform(multipart(route).file(new MockMultipartFile("audio","fake.wav","audio/wav","<script/>".getBytes()))).andExpect(status().isUnsupportedMediaType());
        verifyNoInteractions(recognizer);empty();
    }
    @Test void serviceFailuresAlwaysReleaseTempAudioAndLeaveTypedSearchAvailable() throws Exception {
        for(var code:List.of(SpeechRecognizer.Code.INVALID_AUDIO,SpeechRecognizer.Code.NO_SPEECH,SpeechRecognizer.Code.AUDIO_TOO_LONG,SpeechRecognizer.Code.ASR_UNAVAILABLE)) {
            doThrow(new SpeechRecognizer.Failure(code)).when(recognizer).transcribe(any());
            int status=code==SpeechRecognizer.Code.ASR_UNAVAILABLE?503:code==SpeechRecognizer.Code.AUDIO_TOO_LONG?413:422;
            mvc.perform(multipart(route).file(audio())).andExpect(status().is(status)).andExpect(jsonPath("$.textInputAvailable").value(true));empty();
            mvc.perform(get("/api/products").param("query","Atlas")).andExpect(status().isOk());
        }
    }
    @Test void confirmedTranscriptUsesIdenticalHybridFiltersExactSkuAndPagination() throws Exception {
        String confirmed="TZ-ATLAS-16-512";
        when(recognizer.transcribe(any())).thenReturn(text(confirmed));
        when(vector.nearest(eq(confirmed),anyInt())).thenReturn(List.of(3003L,3001L,3002L));
        var body=json.readTree(mvc.perform(multipart(route).file(audio())).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        for(int page:List.of(0,1)) {
            String fromVoice=mvc.perform(get("/api/products").param("query",body.path("transcription").path("transcript").asText()).param("category","Computer").param("inStock","true").param("size","1").param("page",""+page)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            String direct=mvc.perform(get("/api/products").param("query",confirmed).param("category","Computer").param("inStock","true").param("size","1").param("page",""+page)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            assertThat(json.readTree(fromVoice)).isEqualTo(json.readTree(direct));
            if(page==0)assertThat(json.readTree(fromVoice).path("items").get(0).path("variantId").asLong()).isEqualTo(3001);
        }
    }
    @Test void unrelatedAnonymousPostIsStillProtected() throws Exception {
        mvc.perform(post("/api/products/other")).andExpect(status().isUnauthorized());
    }
}
