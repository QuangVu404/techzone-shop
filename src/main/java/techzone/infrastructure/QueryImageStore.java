package techzone.infrastructure;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import javax.imageio.ImageIO;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import static techzone.infrastructure.ImageEncoder.Code.*;

/** Private bounded staging, actual decode and deletion. Client filenames/MIME are not trusted. */
@Component
public class QueryImageStore {
    private final Path root;
    private final long maxBytes,maxPixels;
    public QueryImageStore(@Value("${techzone.image.temp-dir:out/image-query-temp}") String directory,
                          @Value("${techzone.image.max-bytes:8388608}") long maxBytes,
                          @Value("${techzone.image.max-pixels:20000000}") long maxPixels) {
        root=Path.of(directory).toAbsolutePath().normalize();this.maxBytes=maxBytes;this.maxPixels=maxPixels;
        if(maxBytes<1 || maxBytes>8*1024*1024 || maxPixels<1 || maxPixels>20_000_000)throw new IllegalArgumentException("Invalid image limits");
    }
    public ImageFile stage(InputStream input) {
        Path file=null;boolean success=false;
        try {
            Files.createDirectories(root);file=Files.createTempFile(root,"image-",".upload");
            long count=0;
            try(var output=Files.newOutputStream(file)) {
                byte[] buffer=new byte[8192];int read;
                while((read=input.read(buffer))!=-1) {count+=read;if(count>maxBytes)throw new ImageEncoder.Failure(TOO_LARGE);output.write(buffer,0,read);}
            }
            if(count==0)throw new ImageEncoder.Failure(EMPTY_IMAGE);
            byte[] header;
            try(var stream=Files.newInputStream(file)) {header=stream.readNBytes(8);}
            boolean png=header.length==8 && Arrays.equals(header,new byte[]{(byte)137,80,78,71,13,10,26,10});
            boolean jpeg=header.length>=3 && header[0]==(byte)255 && header[1]==(byte)216 && header[2]==(byte)255;
            if(!png && !jpeg)throw new ImageEncoder.Failure(UNSUPPORTED_MEDIA);
            try(var image=ImageIO.createImageInputStream(file.toFile())) {
                var readers=ImageIO.getImageReaders(image);
                if(!readers.hasNext())throw new ImageEncoder.Failure(INVALID_IMAGE);
                var reader=readers.next();
                try {
                    reader.setInput(image,true,true);
                    if(!Set.of("png","jpeg","jpg").contains(reader.getFormatName().toLowerCase(Locale.ROOT)))throw new ImageEncoder.Failure(UNSUPPORTED_MEDIA);
                    int width=reader.getWidth(0),height=reader.getHeight(0);
                    if(width<=0 || height<=0)throw new ImageEncoder.Failure(INVALID_IMAGE);
                    if((long)width*height>maxPixels)throw new ImageEncoder.Failure(TOO_MANY_PIXELS);
                    if(reader.read(0)==null)throw new ImageEncoder.Failure(INVALID_IMAGE);
                } finally {reader.dispose();}
            } catch(ImageEncoder.Failure failure) {throw failure;}
            catch(IOException|RuntimeException error) {throw new ImageEncoder.Failure(INVALID_IMAGE);}
            success=true;return new ImageFile(file);
        } catch(IOException e) {throw new ImageEncoder.Failure(IMAGE_SEARCH_UNAVAILABLE);}
        finally {if(file!=null && !success)delete(file);}
    }
    private static void delete(Path path) {
        try {Files.deleteIfExists(path);}catch(IOException e) {throw new ImageEncoder.Failure(IMAGE_SEARCH_UNAVAILABLE);}
    }
    public record ImageFile(Path path) implements AutoCloseable {public void close() {delete(path);}}
}
