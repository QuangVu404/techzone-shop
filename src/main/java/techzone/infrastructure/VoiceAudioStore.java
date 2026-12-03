package techzone.infrastructure;

import java.io.*;
import java.nio.file.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import static techzone.infrastructure.SpeechRecognizer.Code.*;
import techzone.infrastructure.SpeechRecognizer.Failure;

/** Bounded staging. Client filenames and claimed MIME types are never used. */
@Component
public class VoiceAudioStore {
    public static final long MAX_BYTES=10*1024*1024;
    private final Path directory;
    private final long maxBytes;

    public VoiceAudioStore(@Value("${techzone.voice.temp-dir:out/voice-temp}") String directory,
                           @Value("${techzone.voice.max-bytes:10485760}") long maxBytes) {
        this.directory=Path.of(directory).toAbsolutePath().normalize(); this.maxBytes=maxBytes;
        if(maxBytes<1 || maxBytes>MAX_BYTES) throw new IllegalArgumentException("Invalid voice upload limit");
    }

    public AudioFile stage(InputStream input) {
        Path file=null; boolean success=false;
        try {
            Files.createDirectories(directory);
            file=Files.createTempFile(directory,"voice-",".audio");
            long length=0;
            byte[] header=new byte[12]; int headerLength=0;
            try(OutputStream output=Files.newOutputStream(file)) {
                byte[] buffer=new byte[8192]; int read;
                while((read=input.read(buffer))!=-1) {
                    length+=read;
                    if(length>maxBytes) throw new Failure(TOO_LARGE);
                    int copy=Math.min(read,header.length-headerLength);
                    System.arraycopy(buffer,0,header,headerLength,copy);headerLength+=copy;
                    output.write(buffer,0,read);
                }
            }
            if(length==0) throw new Failure(EMPTY_AUDIO);
            if(!supported(header,headerLength)) throw new Failure(UNSUPPORTED_MEDIA);
            success=true;
            return new AudioFile(file);
        } catch(IOException e) {throw new Failure(ASR_UNAVAILABLE);}
        finally {
            // A successful stage transfers deletion responsibility to AudioFile.
            if(file!=null && !success) delete(file);
        }
    }

    private static boolean supported(byte[] h,int n) {
        return n>=12 && h[0]=='R' && h[1]=='I' && h[2]=='F' && h[3]=='F'
                && h[8]=='W' && h[9]=='A' && h[10]=='V' && h[11]=='E'
                || n>=4 && (h[0]=='f' && h[1]=='L' && h[2]=='a' && h[3]=='C'
                || h[0]=='O' && h[1]=='g' && h[2]=='g' && h[3]=='S'
                || h[0]==0x1a && h[1]==0x45 && h[2]==(byte)0xdf && h[3]==(byte)0xa3)
                || n>=3 && h[0]=='I' && h[1]=='D' && h[2]=='3'
                || n>=2 && h[0]==(byte)0xff && (h[1]&0xe0)==0xe0;
    }
    private static void delete(Path file) {
        try {Files.deleteIfExists(file);} catch(IOException e) {throw new Failure(ASR_UNAVAILABLE);}
    }
    public record AudioFile(Path path) implements AutoCloseable {
        @Override public void close() {delete(path);}
    }
}
