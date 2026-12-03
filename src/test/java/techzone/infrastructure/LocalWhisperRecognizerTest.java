package techzone.infrastructure;

import static org.assertj.core.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

class LocalWhisperRecognizerTest {
    @TempDir Path directory;
    HttpServer server;
    Path audio;
    Map<String,Object> response;
    int status=200;
    long delay;
    long bodyDelay;
    byte[] raw;
    byte[] received;
    @BeforeEach void setup() throws Exception {
        audio=directory.resolve("input.audio");Files.write(audio,new byte[]{1,2,3});
        response=new HashMap<>(Map.of("modelId",LocalWhisperRecognizer.MODEL,"revision",LocalWhisperRecognizer.REVISION,
                "recipe",LocalWhisperRecognizer.RECIPE,"modelFingerprint","a".repeat(64),"transcript","Tìm máy tính RAM 16 GB","language","vi","durationSeconds",4.2));
        server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/transcribe",exchange->{
            received=exchange.getRequestBody().readAllBytes();
            try {Thread.sleep(delay);}catch(InterruptedException e) {Thread.currentThread().interrupt();}
            byte[] body=raw!=null?raw:new ObjectMapper().writeValueAsBytes(response);
            try {exchange.sendResponseHeaders(status,body.length);try {Thread.sleep(bodyDelay);}catch(InterruptedException e) {Thread.currentThread().interrupt();}exchange.getResponseBody().write(body);}catch(java.io.IOException ignored) { }finally {exchange.close();}
        });server.start();
    }
    @AfterEach void close() {server.stop(0);}
    LocalWhisperRecognizer client(long timeout) {return new LocalWhisperRecognizer(new ObjectMapper(),"http://127.0.0.1:"+server.getAddress().getPort(),timeout,30);}
    @Test void transcribesAndPreservesVietnameseWithPinnedMetadata() {
        var actual=client(2000).transcribe(audio);
        assertThat(actual.transcript()).isEqualTo(response.get("transcript"));assertThat(actual.language()).isEqualTo("vi");assertThat(received).containsExactly(1,2,3);
    }
    @Test void rejectsWrongModelLanguageFingerprintAndInvalidDuration() {
        for(var entry:List.of(Map.entry("revision","wrong"),Map.entry("language","en"),Map.entry("modelFingerprint","bad"),
                Map.entry("durationSeconds",-1),Map.entry("durationSeconds","4.2"),Map.entry("transcript","   "),Map.entry("transcript",123))) {
            Object original=response.put(entry.getKey(),entry.getValue());
            assertThatThrownBy(()->client(2000).transcribe(audio)).isInstanceOfSatisfying(SpeechRecognizer.Failure.class,e->assertThat(e.code()).isEqualTo(SpeechRecognizer.Code.ASR_UNAVAILABLE));
            response.put(entry.getKey(),original);
        }
    }
    @Test void rejectsDurationBeyondConfiguredMaximum() {
        response.put("durationSeconds",30.1);
        assertThatThrownBy(()->client(2000).transcribe(audio)).isInstanceOfSatisfying(SpeechRecognizer.Failure.class,e->assertThat(e.code()).isEqualTo(SpeechRecognizer.Code.AUDIO_TOO_LONG));
    }
    @Test void mapsRecoverableMediaErrorsWithoutExposingServiceBody() {
        for(var entry:Map.of(413,"AUDIO_TOO_LONG",415,"UNSUPPORTED_MEDIA",422,"NO_SPEECH",503,"ASR_UNAVAILABLE").entrySet()) {
            status=entry.getKey();response=Map.of("code",entry.getValue());
            assertThatThrownBy(()->client(2000).transcribe(audio)).isInstanceOfSatisfying(SpeechRecognizer.Failure.class,e->assertThat(e.code().name()).isEqualTo(entry.getValue()));
        }
    }
    @Test void timeoutAndOfflineAreUnavailable() {
        delay=300;
        assertThatThrownBy(()->client(50).transcribe(audio)).isInstanceOf(SpeechRecognizer.Failure.class);
        server.stop(0);
        assertThatThrownBy(()->client(200).transcribe(audio)).isInstanceOf(SpeechRecognizer.Failure.class);
    }
    @Test void forbidsRemoteOriginsAndUnboundedConfiguration() {
        for(String endpoint:List.of("https://127.0.0.1:8092","http://example.com","http://localhost/path","http://user@localhost:8092"))
            assertThatThrownBy(()->new LocalWhisperRecognizer(new ObjectMapper(),endpoint,2000,30)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void bodyDeadlineAndSizeAreBoundedEvenAfterSuccessfulHeaders() {
        bodyDelay=300;
        assertThatThrownBy(()->client(50).transcribe(audio)).isInstanceOf(SpeechRecognizer.Failure.class);
        bodyDelay=0;raw=new byte[65537];
        assertThatThrownBy(()->client(2000).transcribe(audio)).isInstanceOf(SpeechRecognizer.Failure.class);
    }
    @Test void emptyAndMalformedJsonResponsesAreUnavailable() {
        for(String value:List.of(" ","not JSON","[]","null")) {
            raw=value.getBytes();
            assertThatThrownBy(()->client(2000).transcribe(audio)).isInstanceOf(SpeechRecognizer.Failure.class);
        }
    }
    @Test void earlyBusyResponseReleasesUploadFileBeforeReturning() throws Exception {
        try(var listener=new java.net.ServerSocket(0);var executor=java.util.concurrent.Executors.newSingleThreadExecutor()) {
            listener.setSoTimeout(3000);
            var worker=executor.submit(()->{
                try {
                    for(int n=0;n<8;n++)try(var socket=listener.accept()) {
                        socket.setSoTimeout(3000);var input=socket.getInputStream();int matched=0;
                        byte[] end={13,10,13,10};
                        while(matched<4) {int b=input.read();if(b<0)break;matched=b==end[matched]?matched+1:0;}
                        socket.getOutputStream().write("HTTP/1.1 503 Busy\r\nContent-Length: 2\r\nConnection: close\r\n\r\n{}".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
                        socket.getOutputStream().flush();
                    }
                }catch(java.io.IOException e) {throw new java.io.UncheckedIOException(e);}
            });
            var adapter=new LocalWhisperRecognizer(new ObjectMapper(),"http://127.0.0.1:"+listener.getLocalPort(),3000,30);
            for(int n=0;n<8;n++) {
                Files.write(audio,new byte[2*1024*1024]);
                assertThatThrownBy(()->adapter.transcribe(audio)).isInstanceOf(SpeechRecognizer.Failure.class);
                Files.delete(audio);assertThat(audio).doesNotExist();
            }
            worker.get(5,java.util.concurrent.TimeUnit.SECONDS);
        }
    }
}
