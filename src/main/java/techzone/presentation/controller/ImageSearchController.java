package techzone.presentation.controller;

import java.io.IOException;
import java.util.List;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import techzone.application.service.ImageSearchUseCase;
import techzone.infrastructure.ImageEncoder;

@RestController
public class ImageSearchController {
    private final ImageSearchUseCase useCase;
    public ImageSearchController(ImageSearchUseCase useCase) {this.useCase=useCase;}
    @PostMapping(value="/api/products/search/image",consumes="multipart/form-data")
    public Page search(@RequestPart("image") MultipartFile image,
            @RequestParam(required=false) String category,@RequestParam(required=false) String brand,
            @RequestParam(required=false) String minPrice,@RequestParam(required=false) String maxPrice,
            @RequestParam(required=false) String ramMin,@RequestParam(required=false) String storageMin,
            @RequestParam(required=false) Boolean inStock,@RequestParam(required=false) List<String> spec,
            @RequestParam(defaultValue="relevance") String sort,@RequestParam(defaultValue="0") int page,
            @RequestParam(defaultValue="20") int size) {
        var request=CatalogRequestParser.parse("",category,brand,minPrice,maxPrice,ramMin,storageMin,inStock,spec,sort,page,size);
        try(var input=image.getInputStream()) {
            var result=useCase.execute(input,request);
            var items=result.items().stream().map(i->new Item(i.productId(),i.similarity(),i.matchedImageUrl(),i.imageSha256(),i.imageCredit(),false,
                    i.variants().stream().map(SearchController.VariantView::from).toList())).toList();
            return new Page("VISUALLY_SIMILAR_PRODUCTS",page,size,null,result.indexVersion(),items);
        } catch(IOException e) {throw new ImageEncoder.Failure(ImageEncoder.Code.INVALID_IMAGE);}
    }
    public record Page(String matchBasis,int page,int pageSize,Long total,String indexVersion,List<Item> items) { }
    public record Item(long productId,double similarity,String matchedImageUrl,String imageSha256,java.util.Map<String,String> imageCredit,boolean configurationEvidence,List<SearchController.VariantView> variants) { }
}
