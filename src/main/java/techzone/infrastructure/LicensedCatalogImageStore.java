package techzone.infrastructure;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import javax.imageio.ImageIO;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Component;

/** Staged, licensed raster input only. Does not fetch third-party URLs. */
@Component
public class LicensedCatalogImageStore {
	private final ResourceLoader resources;
	private final Path root;
	public LicensedCatalogImageStore(ResourceLoader resources,
			@Value("${techzone.catalog.images.root-dir:out/catalog-images}") String root) {
		this.resources=resources; this.root=Path.of(root).toAbsolutePath().normalize();
	}
	public Raster validate(String location, String expectedHash) throws IOException {
		if(location==null || !(location.startsWith("classpath:") || location.startsWith("file:")))
			throw new IllegalArgumentException("Raster must be staged as classpath/file; remote image download is disabled");
		if(expectedHash==null || !expectedHash.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("Image SHA-256 is required");
		byte[] bytes;
		try(var in=resources.getResource(location).getInputStream()) { bytes=in.readNBytes(8*1024*1024+1); }
		if(bytes.length>8*1024*1024) throw new IllegalArgumentException("Raster exceeds 8 MiB");
		if(!expectedHash.equals(TechZoneFixtureFeedSource.sha256(bytes))) throw new IllegalArgumentException("Image SHA-256 mismatch");
		try(var input=ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
			var readers=ImageIO.getImageReaders(input);
			if(!readers.hasNext()) throw new IllegalArgumentException("Invalid raster format");
			var reader=readers.next();
			try {
				reader.setInput(input);
				String format=reader.getFormatName().toLowerCase(Locale.ROOT);
				if(!Set.of("png","jpeg","jpg").contains(format)) throw new IllegalArgumentException("Only PNG/JPEG raster is supported");
				int width=reader.getWidth(0),height=reader.getHeight(0);
				if(width<=0 || height<=0 || (long)width*height>20_000_000) throw new IllegalArgumentException("Invalid raster dimensions");
				if(reader.read(0)==null) throw new IllegalArgumentException("Undecodable raster");
				return new Raster(bytes,expectedHash,format.equals("png") ? "image/png" : "image/jpeg",width,height);
			} finally { reader.dispose(); }
		}
	}
	public String publish(Raster raster) throws IOException {
		Files.createDirectories(root);
		String filename=raster.sha256()+(raster.mediaType().equals("image/png") ? ".png" : ".jpg");
		Path target=root.resolve(filename);
		if(Files.exists(target)) {
			if(!TechZoneFixtureFeedSource.sha256(Files.readAllBytes(target)).equals(raster.sha256())) throw new IOException("Existing raster content is corrupt");
		} else {
			Path temp=Files.createTempFile(root,"licensed-",".tmp");
			try { Files.write(temp,raster.bytes()); Files.move(temp,target,StandardCopyOption.REPLACE_EXISTING); }
			finally { Files.deleteIfExists(temp); }
		}
		return "/catalog/licensed/"+filename;
	}
	public record Raster(byte[] bytes,String sha256,String mediaType,int width,int height) {}
	public Path publishedPath(String imageUrl,String hash) {
		if(!isPublishedValid(imageUrl,hash))throw new IllegalStateException("Licensed image missing or corrupt");
		return root.resolve(imageUrl.substring(imageUrl.lastIndexOf('/')+1));
	}
	public boolean isPublishedValid(String imageUrl,String hash) {
		if(imageUrl==null || hash==null || !hash.matches("[0-9a-f]{64}")
				|| !imageUrl.matches("/catalog/licensed/"+hash+"\\.(png|jpg)")) return false;
		Path file=root.resolve(imageUrl.substring(imageUrl.lastIndexOf('/')+1));
		try {
			return Files.isRegularFile(file) && !Files.isSymbolicLink(file) && Files.size(file)<=8*1024*1024
					&& hash.equals(TechZoneFixtureFeedSource.sha256(Files.readAllBytes(file)));
		} catch(IOException failure) { return false; }
	}
}
