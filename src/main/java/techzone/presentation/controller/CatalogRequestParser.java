package techzone.presentation.controller;

import java.util.*;
import techzone.domain.discovery.SearchRequest;

/** Shared HTTP filter parsing for typed UC01 and SD11; business predicates remain in the domain/repository. */
public final class CatalogRequestParser {
    private CatalogRequestParser() { }
    public static SearchRequest parse(String query,String category,String brand,String minPrice,String maxPrice,
            String ramMin,String storageMin,Boolean inStock,List<String> spec,String sort,int page,int size) {
        Map<String,String> filters=new LinkedHashMap<>();
        put(filters,"category",category);put(filters,"brand",brand);put(filters,"minPrice",minPrice);put(filters,"maxPrice",maxPrice);
        for(String key:List.of("minPrice","maxPrice"))if(filters.containsKey(key)) {
            SearchRequest.numericFilter(filters.get(key),key);
        }
        if(ramMin!=null && !ramMin.isBlank())filters.put("spec.RAM.min",SearchRequest.normalizeCapacityGb(ramMin).stripTrailingZeros().toPlainString());
        if(storageMin!=null && !storageMin.isBlank())filters.put("spec.STORAGE.min",SearchRequest.normalizeCapacityGb(storageMin).stripTrailingZeros().toPlainString());
        if(inStock!=null)filters.put("inStock",inStock.toString());
        if(spec!=null)for(String item:spec) {
            int separator=item==null?-1:item.indexOf('=');
            if(separator<=0 || separator==item.length()-1)throw new IllegalArgumentException("spec must use KEY=VALUE");
            String key=item.substring(0,separator).trim();
            if(!key.matches("[A-Za-z0-9_-]{1,64}"))throw new IllegalArgumentException("spec key contains unsupported characters");
            filters.put("spec."+key.toUpperCase(),item.substring(separator+1).trim());
        }
        return SearchRequest.forCatalog(query,filters,sort,page,size);
    }
    private static void put(Map<String,String> filters,String key,String value) {if(value!=null && !value.isBlank())filters.put(key,value.trim());}
}
