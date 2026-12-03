# Catalog, dữ liệu và thu thập

## Nguồn và phạm vi hiện hành

Pipeline: crawl → snapshot → normalize → preview → review/approval manifest → import/replay → refresh TEXT/IMAGE → vector build. TechAPI cung cấp thông số; TechZone quản lý SKU, giá, tồn, bảo hành, active/commercial decision và compatibility. Source không tự tạo tồn hoặc rule.

Snapshot tại `data/catalog/` có400record; identity gốc và revision `e7332b9dcbc7de2b094620dd4c6c20d254c77b6f` được giữ. 198 cấu hình chuẩn hóa (92 Computer/8 Smartphone/98 Peripheral),202REVIEW; watch/category chưa chốt không tự biến thành MobileAccessory. Catalog DEMO tổng215SKU/214active (198nguồn +7business gồm1inactive +10photo),208Product hiển thị.

Catalog có4619technical_spec,2617ô core theo214SKU. Trong đó stage specifications thêm1276fact:1238cấu hình nội bộ và38quan sát modelApple. Đủ trường để trình diễn không đồng nghĩa tất cả là thông số hãng đúng từng SKU. Không đưa cấu hình nội bộ vào attestation. Quan sát hãng có điều kiện đo/model/source riêng; không suy upstream verified=true thành xác minh.

Giữ nguyên byte các snapshot/approval/rights/manifests tại `data/` và corpus `docs/evaluation/` vì bootstrap/checksum/identity phụ thuộc chúng. Có11raster có quyền/9Product/14SKU,200SKU chỉ illustration. Minh họa không vào image embedding.

## Thu thập và nghiên cứu

- [crawl-techapi-catalog.ps1](../tools/crawl-techapi-catalog.ps1) tải snapshot có revision/hash; default ghi `out/catalog-crawl/`, không ghi đè source đã import. Identity dùng [techapi-source-identity.ps1](../tools/techapi-source-identity.ps1).
- [catalog_research.py](../tools/catalog_research.py) là CLI read-only: refresh source/so sánh, metadata discovery Commons; dừng ngay429. Xem `python tools/catalog_research.py --help`. Không approve/import/tự chọn option tạo SKU hoặc crawl ảnh chưa có quyền.
- `tools/image/prepare_corpus.py` thu thập corpus có license; `generate-catalog-image-fixture.py` tạo fixture kiểm thử, không dùng để tuyên bố chất lượng ảnh production.
- [new-techapi-review-manifest.ps1](../tools/new-techapi-review-manifest.ps1) sinh template approval độc lập, mặc định PRODUCTION với approved=false; reviewer tự quyết định, không tự duyệt thương mại. [audit-techapi-catalog.sql](../tools/audit-techapi-catalog.sql) kiểm tra chỉ đọc.

## Bootstrap và enrichment

`tools/startup/demo_catalog.py` nạp DEMO có journal; `catalog_details.py` bổ sung nested/nguồn hãng và sửa đúng7fact Kensington sai có review; `catalog_specifications.py` bổ sung bộ trường core từ manifest pinned. Chỉ database DEMO, đúngsource/SKU/model/batch/hash/value/unit; conflict rollback. Không reset stock/order/cart/approval, không sửa fact verified/attested hoặc tự gán verified_at. Timestamp correction ảnh chỉ đúngasset/hash/receipt đã chốt.

Nguồn giá/tồn/approval demo là `data/demo/`; inventory mới50/SKU cho fixture này, không suy từ crawl. Fixture Atlas/Dock/Nova có tồn/rule riêng phục vụ UC08/UC12. Chạy lại không reset tồn đã tiêu thụ. Journal đổi cần review, không ép chạy lại seed.

## Preview, import và gate

Batch bất biến theo sourceKey/hash/normalizerVersion. Preview đồng thời lấy advisory transaction lock trước lookup/insert để cùng batchId; không query lại transaction đã aborted. Import khóa batch, kiểm live state/reviewer/manifest rồi ghi catalog+provenance một transaction. Product identity tách configuration/variant; category/subtype đổi hoặc conflict đi REVIEW. Replay không nhân đôi ID/dữ liệu.

SYNTHETIC_TEST chỉ khi cả profile và DB là TEST/DEMO; production cần approval độc lập/sellable. Gate áp theovariant ở search/detail/compare/cart/checkout/UC12/index; không tắt product cha để che mộtSKU, không đổi lịch sửorder. Attribution/source/license giữ trong API/UI, không đưa vào dense content.

CLI trên stack đã quản lý:

```sh
python tools/primary.py catalog --command preview --property techzone.catalog.source-key=TECHAPI_CC_BY_SA_V1 --property techzone.catalog.source-location=file:/catalog/source/techapi-products-v1-snapshot.json
python tools/primary.py catalog --command import --property techzone.catalog.source-key=TECHAPI_CC_BY_SA_V1 --property techzone.catalog.source-location=file:/catalog/source/techapi-products-v1-snapshot.json --property techzone.catalog.approval-location=file:/catalog/demo/techapi-approval.json
python tools/primary.py catalog --command refresh-index
```

`approve-commerce` cho batch IMPORTED và manifest PRODUCTION đúng source/hash/reviewer; không tự đổi inventory/compatibility/verification. `verify-spec` yêu cầu spec-id/expected-value/expected-unit/reviewer/evidence, timestamp server và biên bản khớp facts hiện hành. Đây là CLI tin cậy, không HTTP public.

## Xác minh kỹ thuật và ảnh

collected_at thuộc provenance; verified_at không được lấy từ thời điểmcrawl. Domain/API/UC12/TEXT dùng cùng điều kiện: key/value/source không rỗng hoặc Unicode whitespace, timestamp và evidence/attestation hợp lệ; feed cần đúngspec/value/unit/source. Known khác verified. UI giữ “Có thông tin” cho known/nonverified và “Đã xác minh” cho verified, không tự xác nhận cấu hình nội bộ.

LicensedCatalogImages chỉ nhận raster cóhash/mapping/source/license/reviewer; ảnh model dùng chungSKU không là evidence cấu hình. IMAGE manifest không lấy URLlegacy hoặc illustration. Catalog/query dùng cùng SigLIP; quy trình ở [AI_DESIGN](AI_DESIGN.md).

## Schema và kiểm tra

SQL chuẩn46bảng/333cột/58FK;36ORM domain. Bốn [migration](migrations/) theo thứ tự tên, không đổi byte hoặc reapply governance sau quality để hạpolicy. `techapi-legacy-synthetic.csv` phục vụ audit nguồn lịch sử, vẫn cần cho toolaudit. Không bulk đổi timestamp/môi trường dữ liệu cũ. Dùng PostgreSQL độc lập theo [TESTING](TESTING.md).

[remediate-techapi-verification.sql](../tools/remediate-techapi-verification.sql) là công cụ recovery vẫn được regression test: chỉ clear timestamp của ID có hồ sơ `catalog_verified_at_correction` với reviewer ACTIVE đúng role, đầy đủ expected fields còn khớp và chưa có intentional attestation. Không có allowlist thì không đổi dòng nào; applied_at lưu vết, chạy lặp không áp lại. Không dùng nó như migration tự động hoặc sửa hàng loạt.

`catalog_information_check.py`, `catalog_specification_check.py`, `catalog_specification_browser_check.py` kiểm completeness/API/UI; `demo_reproduction_test.py` xác minh DB/index mới, replay và invariant, không mua vàoDB đang sử dụng. Output dưới `out/reports/`.
