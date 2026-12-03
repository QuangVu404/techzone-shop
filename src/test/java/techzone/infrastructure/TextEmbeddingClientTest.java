package techzone.infrastructure;

import static org.assertj.core.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.util.*;
import org.junit.jupiter.api.Test;

class TextEmbeddingClientTest {
    ObjectMapper json=new ObjectMapper();
    @Test void validatesWireModelAndEmbeddingDimensions() throws Exception {
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/encode",exchange->{
            double[] v=new double[384];v[0]=1;
            var request=json.readTree(exchange.getRequestBody());
            assertThat(request.path("kind").asText()).isEqualTo("query");
            byte[] body=json.writeValueAsBytes(Map.of("modelId",TextEmbeddingClient.MODEL,"revision",TextEmbeddingClient.REVISION,"modelFingerprint","a".repeat(64),"dimensions",384,"recipe",TextEmbeddingClient.RECIPE,
                    "queryCache",Map.of("capacity",128,"ttlSeconds",60,"storage","bounded-memory-only"),"vectors",List.of(v)));
            exchange.sendResponseHeaders(200,body.length);exchange.getResponseBody().write(body);exchange.close();
        });server.start();
        try {
            var client=new TextEmbeddingClient(json,"http://127.0.0.1:"+server.getAddress().getPort(),1000,1000);
            assertThat(client.encode(List.of("máy tính"),true).vectors().getFirst()[0]).isEqualTo(1);
        } finally {server.stop(0);}
    }
    @Test void timeoutIsBoundedAndRemoteOriginsAreRejected() throws Exception {
        assertThatThrownBy(()->new TextEmbeddingClient(json,"https://remote.example",50,50)).isInstanceOf(IllegalArgumentException.class);
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/encode",exchange->{try {Thread.sleep(300);}catch(InterruptedException e){Thread.currentThread().interrupt();}exchange.close();});server.start();
        try {
            var client=new TextEmbeddingClient(json,"http://127.0.0.1:"+server.getAddress().getPort(),50,50);
            long started=System.nanoTime();assertThatThrownBy(()->client.encode(List.of("query"),true)).isInstanceOf(IllegalStateException.class);
            assertThat((System.nanoTime()-started)/1_000_000).isLessThan(1000);
        } finally {server.stop(0);}
    }
}
