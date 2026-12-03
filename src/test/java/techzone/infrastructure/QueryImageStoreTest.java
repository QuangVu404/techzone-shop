package techzone.infrastructure;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import java.io.*;
import java.nio.file.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import techzone.application.service.*;
import techzone.domain.discovery.SearchRequest;
import java.util.Map;

class QueryImageStoreTest {
    @TempDir Path directory;
    byte[] png(int w,int h) throws Exception {var out=new ByteArrayOutputStream();ImageIO.write(new BufferedImage(w,h,BufferedImage.TYPE_INT_RGB),"png",out);return out.toByteArray();}
    QueryImageStore store(long bytes,long pixels) {return new QueryImageStore(directory.toString(),bytes,pixels);}
    void empty() throws Exception {try(var files=Files.list(directory)) {assertThat(files).isEmpty();}}
    @Test void actualRasterAcceptedAndDeletedWithoutTrustingFilename() throws Exception {
        byte[] bytes=png(12,8);try(var image=store(10000,1000).stage(new ByteArrayInputStream(bytes))) {assertThat(Files.readAllBytes(image.path())).isEqualTo(bytes);}empty();
    }
    @Test void rejectsEmptySpoofedAndCorruptMediaAndCleansAllPaths() throws Exception {
        for(byte[] bytes:new byte[][]{new byte[0],"<svg/>".getBytes(),new byte[]{(byte)137,80,78,71,13,10,26,10,0}})
            assertThatThrownBy(()->store(10000,1000).stage(new ByteArrayInputStream(bytes))).isInstanceOf(ImageEncoder.Failure.class);
        empty();
    }
    @Test void actualBytesAndPixelsAreBoundedBeforeEncoding() throws Exception {
        byte[] bytes=png(12,8);
        assertThatThrownBy(()->store(10,1000).stage(new ByteArrayInputStream(bytes))).isInstanceOfSatisfying(ImageEncoder.Failure.class,e->assertThat(e.code()).isEqualTo(ImageEncoder.Code.TOO_LARGE));
        assertThatThrownBy(()->store(10000,95).stage(new ByteArrayInputStream(bytes))).isInstanceOfSatisfying(ImageEncoder.Failure.class,e->assertThat(e.code()).isEqualTo(ImageEncoder.Code.TOO_MANY_PIXELS));empty();
    }
    @Test void partialUploadFailureDeletesAlreadyStagedBytes() throws Exception {
        InputStream input=new InputStream() {int n;public int read() throws IOException {if(n++>8)throw new IOException("interrupted");return 1;}};
        assertThatThrownBy(()->store(10000,1000).stage(input)).isInstanceOf(ImageEncoder.Failure.class);empty();
    }
    @Test void indexFailureDeletesImageAndNeverQueriesCatalog() throws Exception {
        var index=mock(ImageVectorIndex.class);var catalog=mock(CatalogSearchReader.class);
        when(index.nearest(any(),anyInt())).thenThrow(new ImageEncoder.Failure(ImageEncoder.Code.IMAGE_SEARCH_UNAVAILABLE));
        var service=new ImageSearchUseCase(store(10000,1000),index,catalog,true,100);byte[] bytes=png(4,4);
        assertThatThrownBy(()->service.execute(new ByteArrayInputStream(bytes),SearchRequest.forCatalog("",Map.of(),"relevance",0,5))).isInstanceOf(ImageEncoder.Failure.class);
        verifyNoInteractions(catalog);empty();
    }
    @Test void disabledImageFeatureDoesNotCallAnIndex() throws Exception {
        var index=mock(ImageVectorIndex.class);var service=new ImageSearchUseCase(store(10000,1000),index,mock(CatalogSearchReader.class),false,100);
        assertThatThrownBy(()->service.execute(new ByteArrayInputStream(new byte[0]),SearchRequest.forCatalog("",Map.of(),"relevance",0,5))).isInstanceOf(ImageEncoder.Failure.class);verifyNoInteractions(index);empty();
    }
    @Test void unavailableStagingIsOperationalFailureRatherThanInvalidUserMedia() throws Exception {
        Path occupied=directory.resolve("not-a-directory");Files.writeString(occupied,"owned test file");
        var store=new QueryImageStore(occupied.toString(),10000,1000);byte[] bytes=png(4,4);
        assertThatThrownBy(()->store.stage(new ByteArrayInputStream(bytes))).isInstanceOfSatisfying(ImageEncoder.Failure.class,e->assertThat(e.code()).isEqualTo(ImageEncoder.Code.IMAGE_SEARCH_UNAVAILABLE));
    }
}
