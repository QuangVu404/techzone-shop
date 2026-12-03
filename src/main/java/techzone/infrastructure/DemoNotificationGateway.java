package techzone.infrastructure;

import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.io.IOException;

/** Persistent local confirmation inbox, keyed by immutable delivery key. Never sends email. */
public final class DemoNotificationGateway implements NotificationGateway {
    private final Path root;
    public DemoNotificationGateway(Path root) { this.root=root.toAbsolutePath().normalize(); }
    @Override public synchronized void sendConfirmation(String key,long id,String number,String email) {
        if(!key.equals("order-confirmed:"+id) || email==null || !email.contains("@"))
            throw new IllegalArgumentException("Invalid demo confirmation context");
        String content="DEMO - local email confirmation\n"+key+"\n"+number+"\n"+email+"\nCONFIRMED\n";
        Path target=root.resolve("order-"+id+".txt");
        try {
            Files.createDirectories(root);
            if(Files.exists(target)) {
                if(!Files.readString(target).equals(content)) throw new IllegalStateException("Delivery key context changed");
                return;
            }
            Path temp=Files.createTempFile(root,"delivery-",".tmp");
            try {
                Files.writeString(temp,content,StandardCharsets.UTF_8);
                Files.move(temp,target,StandardCopyOption.ATOMIC_MOVE);
            } finally { Files.deleteIfExists(temp); }
        } catch(IOException failure) { throw new IllegalStateException("Local demo inbox unavailable",failure); }
    }
}
