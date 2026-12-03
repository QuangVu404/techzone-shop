package techzone.infrastructure;
import static org.assertj.core.api.Assertions.*;
import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.net.http.*;
import java.time.Duration;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
class ProviderHttpTest {
    HttpServer server;
    CountDownLatch release=new CountDownLatch(1);
    private HttpRequest request(Duration timeout){return HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+server.getAddress().getPort()+"/")).timeout(timeout).GET().build();}
    @AfterEach void stop(){release.countDown();server.stop(0);}
    @Test void bodyStallAfterSuccessfulHeadersStillMeetsDeadline() throws Exception {
        server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/",e->{e.sendResponseHeaders(200,0);e.getResponseBody().write(123);e.getResponseBody().flush();try{release.await(5,TimeUnit.SECONDS);}catch(InterruptedException x){Thread.currentThread().interrupt();}e.close();});server.start();
        long start=System.nanoTime();
        assertThatThrownBy(()->ProviderHttp.send(HttpClient.newHttpClient(),request(Duration.ofMillis(150)))).isInstanceOf(HttpTimeoutException.class);
        assertThat(Duration.ofNanos(System.nanoTime()-start)).isLessThan(Duration.ofSeconds(2));
    }
    @Test void oversizedResponseIsCancelledBeforeUnboundedBuffering() throws Exception {
        server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/",e->{byte[] bytes=new byte[70000];e.sendResponseHeaders(200,bytes.length);try{e.getResponseBody().write(bytes);}finally{e.close();}});server.start();
        assertThatThrownBy(()->ProviderHttp.send(HttpClient.newHttpClient(),request(Duration.ofSeconds(2)))).isInstanceOf(java.io.IOException.class).hasMessageContaining("exceeds limit");
    }
}
