package techzone.infrastructure;

import java.io.IOException;
import java.net.http.*;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.Flow;

/** Fixed-provider transport: bound both response bytes and the entire response-body deadline. */
final class ProviderHttp {
    private ProviderHttp(){}
    static HttpResponse<byte[]> send(HttpClient client,HttpRequest request) throws IOException,InterruptedException {
        var future=client.sendAsync(request,info->new BoundedBody());
        try {return future.get(request.timeout().orElse(Duration.ofSeconds(8)).toMillis(),TimeUnit.MILLISECONDS);}
        catch(TimeoutException failure){future.cancel(true);throw new HttpTimeoutException("Provider response deadline exceeded");}
        catch(InterruptedException failure){future.cancel(true);throw failure;}
        catch(ExecutionException failure){
            if(failure.getCause() instanceof IOException io)throw io;
            throw new IOException("Provider response unavailable");
        }
    }
    private static final class BoundedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final HttpResponse.BodySubscriber<byte[]> delegate=HttpResponse.BodySubscribers.ofByteArray();
        private Flow.Subscription subscription;
        private long size;
        public CompletionStage<byte[]> getBody(){return delegate.getBody();}
        public void onSubscribe(Flow.Subscription value){subscription=value;delegate.onSubscribe(value);}
        public void onNext(List<ByteBuffer> buffers){
            size+=buffers.stream().mapToLong(ByteBuffer::remaining).sum();
            if(size>65536){subscription.cancel();delegate.onError(new IOException("Provider response exceeds limit"));}
            else delegate.onNext(buffers);
        }
        public void onError(Throwable failure){delegate.onError(failure);}
        public void onComplete(){delegate.onComplete();}
    }
}
