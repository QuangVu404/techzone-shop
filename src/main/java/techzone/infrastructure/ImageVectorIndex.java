package techzone.infrastructure;

import java.nio.file.Path;
import java.util.List;

/** Independent SD11 port; never a default VectorIndex provider for UC01 text or UC12. */
public interface ImageVectorIndex {
    Candidates nearest(Path image,int productLimit);
    record Match(long productId,List<Long> variantIds,double similarity,String imageUrl,String imageSha256,java.util.Map<String,String> imageCredit) { }
    record Candidates(String indexVersion,List<Match> products) { }
}
