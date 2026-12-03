package techzone.infrastructure;

import static org.assertj.core.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

class LocalSiglipImageEncoderTest {
    @TempDir Path directory;
    HttpServer server;Path image;int status=200;long delay,bodyDelay;byte[] raw;
    Map<String,Object> value;
    @BeforeEach void setup() throws Exception {
        image=directory.resolve("photo.png");Files.write(image,new byte[]{1,2});
        double[] vector=new double[768];vector[0]=1;
        value=new HashMap<>(Map.of("modelId",LocalSiglipImageEncoder.MODEL,"revision",LocalSiglipImageEncoder.REVISION,"recipe",LocalSiglipImageEncoder.RECIPE,"modelFingerprint","c".repeat(64),"dimensions",768,"vector",vector));
        server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/",exchange->{
            exchange.getRequestBody().readAllBytes();try {Thread.sleep(delay);}catch(InterruptedException e) {Thread.currentThread().interrupt();}
            byte[] bytes=raw==null?new ObjectMapper().writeValueAsBytes(value):raw;
            try {exchange.sendResponseHeaders(status,bytes.length);try {Thread.sleep(bodyDelay);}catch(InterruptedException e) {Thread.currentThread().interrupt();}exchange.getResponseBody().write(bytes);}catch(java.io.IOException ignored) { }finally {exchange.close();}
        });server.start();
    }
    @AfterEach void close() {server.stop(0);}
    LocalSiglipImageEncoder client(long timeout) {return new LocalSiglipImageEncoder(new ObjectMapper(),"http://127.0.0.1:"+server.getAddress().getPort(),timeout);}
    @Test void realHttpContractValidatesModelAndUnitVector() {assertThat(client(2000).encode(image).vector()[0]).isEqualTo(1);assertThat(client(2000).metadata().dimensions()).isEqualTo(768);}
    @Test void malformedModelDimensionAndNonNormalizedVectorAreUnavailable() {
        for(var entry:Map.of("revision","wrong","dimensions",2,"modelFingerprint","bad","vector",new double[768]).entrySet()) {
            Object previous=value.put(entry.getKey(),entry.getValue());assertThatThrownBy(()->client(2000).encode(image)).isInstanceOf(ImageEncoder.Failure.class);value.put(entry.getKey(),previous);
        }
    }
    @Test void boundedHeadersBodyAndResponseSizeHandleUnavailableDependency() {
        delay=300;assertThatThrownBy(()->client(50).encode(image)).isInstanceOf(ImageEncoder.Failure.class);
        delay=0;bodyDelay=300;assertThatThrownBy(()->client(100).encode(image)).isInstanceOf(ImageEncoder.Failure.class);
        bodyDelay=0;raw=new byte[65537];assertThatThrownBy(()->client(2000).encode(image)).isInstanceOf(ImageEncoder.Failure.class);
    }
    @Test void emptyJsonAndUnavailableServiceAreRecoverable() {
        for(String text:List.of("null","{}","[]","not JSON"," ")) {raw=text.getBytes();assertThatThrownBy(()->client(2000).encode(image)).isInstanceOf(ImageEncoder.Failure.class);}
        server.stop(0);assertThatThrownBy(()->client(200).encode(image)).isInstanceOf(ImageEncoder.Failure.class);
    }
    @Test void mapsMediaErrorsAndForbidsRemoteOrigins() {
        for(var entry:Map.of(413,"TOO_MANY_PIXELS",415,"UNSUPPORTED_MEDIA",422,"INVALID_IMAGE",503,"IMAGE_SEARCH_UNAVAILABLE").entrySet()) {
            status=entry.getKey();value=Map.of("code",entry.getValue());assertThatThrownBy(()->client(2000).encode(image)).isInstanceOfSatisfying(ImageEncoder.Failure.class,e->assertThat(e.code().name()).isEqualTo(entry.getValue()));
        }
        assertThatThrownBy(()->new LocalSiglipImageEncoder(new ObjectMapper(),"https://example.com",2000)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void earlyBusyResponseReleasesUploadFileBeforeReturning() throws Exception {
        try(var listener=new java.net.ServerSocket(0);var executor=java.util.concurrent.Executors.newSingleThreadExecutor()) {
            listener.setSoTimeout(3000);
            var worker=executor.submit(()->{
                try {
                    for(int n=0;n<8;n++)try(var socket=listener.accept()) {
                        socket.setSoTimeout(3000);var input=socket.getInputStream();int matched=0;byte[] end={13,10,13,10};
                        while(matched<4) {int b=input.read();if(b<0)break;matched=b==end[matched]?matched+1:0;}
                        socket.getOutputStream().write("HTTP/1.1 503 Busy\r\nContent-Length: 2\r\nConnection: close\r\n\r\n{}".getBytes(java.nio.charset.StandardCharsets.US_ASCII));socket.getOutputStream().flush();
                    }
                }catch(java.io.IOException e) {throw new java.io.UncheckedIOException(e);}
            });
            var adapter=new LocalSiglipImageEncoder(new ObjectMapper(),"http://127.0.0.1:"+listener.getLocalPort(),3000);
            for(int n=0;n<8;n++) {
                Files.write(image,new byte[2*1024*1024]);assertThatThrownBy(()->adapter.encode(image)).isInstanceOf(ImageEncoder.Failure.class);
                Files.delete(image);assertThat(image).doesNotExist();
            }
            worker.get(5,java.util.concurrent.TimeUnit.SECONDS);
        }
    }
}
